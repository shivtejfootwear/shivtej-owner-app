-- Owner update 50: bill numbers by phone (blocks of 5000, phone name, 45-day reuse).
-- Run in Supabase SQL editor (or with the owner tools). Safe to run twice.

-- 1) the block table keeps the phone name, when the phone was last seen, and whether the block is closed
alter table bill_blocks add column if not exists device_name text;
alter table bill_blocks add column if not exists last_seen timestamptz not null default now();
alter table bill_blocks add column if not exists closed boolean not null default false;

-- 2) the last number of the 5000 block that contains this number (343 -> 5000, 5001 -> 10000, ...)
create or replace function _bill_block_end(p_start integer) returns integer
language sql immutable as $$ select (((p_start - 1) / 5000) + 1) * 5000 $$;

-- 3) the phone name, made unique: "OnePlus", then "OnePlus 2" when another phone already has it
create or replace function _bill_device_name(p_device text, p_name text) returns text
language plpgsql as $$
declare
  base text := left(coalesce(nullif(btrim(p_name), ''), 'Phone'), 30);
  cand text := base;
  n integer := 1;
begin
  while exists (select 1 from bill_blocks where device_name = cand and device_id <> p_device) loop
    n := n + 1;
    cand := base || ' ' || n;
  end loop;
  return cand;
end $$;

-- 4) the block for one phone
drop function if exists owner_bill_block(text, text, integer);
drop function if exists _next_bill_block(text, integer);

create or replace function _next_bill_block(p_device text, p_name text) returns jsonb
language plpgsql security definer set search_path = public as $$
declare
  v_name text;
  v_stale bill_blocks%rowtype;
  v_used integer;
  v_old_end integer;
  v_max integer;
  v_start integer;
  v_end integer;
begin
  if coalesce(length(p_device), 0) < 8 then raise exception 'BAD_DEVICE'; end if;
  -- one phone at a time, so two phones can never be given the same numbers
  perform pg_advisory_xact_lock(hashtext('bill_block_alloc'));
  v_name := _bill_device_name(p_device, p_name);

  -- a phone not seen for 45 days: the numbers it did not use go to this phone, from the number after its last used one
  select * into v_stale from bill_blocks b
   where not b.closed and b.device_id <> p_device and b.last_seen < now() - interval '45 days'
   order by b.start_no limit 1 for update;
  if found then
    v_old_end := v_stale.end_no;
    select greatest(v_stale.start_no - 1, coalesce(max(n), 0)) into v_used
      from (select bill_no::integer as n from pos_bills
             where meta->>'device_id' = v_stale.device_id and bill_no ~ '^[0-9]{1,9}$') t
     where n between v_stale.start_no and v_stale.end_no;
    update bill_blocks set closed = true, end_no = v_used where id = v_stale.id;
    if v_used < v_old_end then
      v_start := v_used + 1;
      v_end := v_old_end;
      insert into bill_blocks (device_id, start_no, end_no, device_name, last_seen, closed)
        values (p_device, v_start, v_end, v_name, now(), false);
      return jsonb_build_object('start', v_start, 'end', v_end, 'name', v_name, 'reused', true);
    end if;
  end if;

  -- a new block: after the highest number used or given so far, up to the end of its 5000 block
  select greatest(
    coalesce((select max(bill_no::integer) from pos_bills where bill_no ~ '^[0-9]{1,9}$'), 0),
    coalesce((select max(end_no) from bill_blocks), 0)) into v_max;
  v_start := v_max + 1;
  v_end := _bill_block_end(v_start);
  insert into bill_blocks (device_id, start_no, end_no, device_name, last_seen, closed)
    values (p_device, v_start, v_end, v_name, now(), false);
  return jsonb_build_object('start', v_start, 'end', v_end, 'name', v_name, 'reused', false);
end $$;

create or replace function owner_bill_block(p_code text, p_device text, p_name text default null) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return _next_bill_block(p_device, p_name);
end $$;

-- 5) the phone says it is online: keeps its blocks "seen" and tells how many of its blocks are still open
create or replace function owner_bill_device_seen(p_code text, p_device text) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  update bill_blocks set last_seen = now() where device_id = p_device;
  return jsonb_build_object('ok', true,
    'open', (select count(*) from bill_blocks where device_id = p_device and not closed));
end $$;

-- 6) the phone name changed in Settings
create or replace function owner_bill_device_rename(p_code text, p_device text, p_name text) returns jsonb
language plpgsql security definer set search_path = public as $$
declare v_name text;
begin
  perform _owner_ok(p_code);
  if coalesce(length(p_device), 0) < 8 then raise exception 'BAD_DEVICE'; end if;
  v_name := _bill_device_name(p_device, p_name);
  update bill_blocks set device_name = v_name where device_id = p_device;
  return jsonb_build_object('ok', true, 'name', v_name);
end $$;

-- 7) who may call them: only the owner functions (they check the owner code); the helpers are not exposed
revoke all on function _next_bill_block(text, text) from public, anon, authenticated;
revoke all on function _bill_device_name(text, text) from public, anon, authenticated;
revoke all on function _bill_block_end(integer) from public, anon, authenticated;
revoke all on function owner_bill_block(text, text, text) from public;
revoke all on function owner_bill_device_seen(text, text) from public;
revoke all on function owner_bill_device_rename(text, text, text) from public;
grant execute on function owner_bill_block(text, text, text) to anon, authenticated;
grant execute on function owner_bill_device_seen(text, text) to anon, authenticated;
grant execute on function owner_bill_device_rename(text, text, text) to anon, authenticated;

-- 8) the old bill numbers are kept here when the bills are renumbered (step 2, run only after the new APK is installed)
alter table pos_bills add column if not exists old_bill_no text;
