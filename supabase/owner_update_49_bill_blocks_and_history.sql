-- Owner update 49 (already applied live on project rvufigsdclnzelmepigb, 1 Jan 2027).
-- 1. Bill numbers: each phone gets its own block of 200 numbers from the server (no two phones share a number).
-- 2. Staff location: no history rows any more; only the last position of each staff member is kept.
-- 3. Old history rows removed (the location history was not to be kept).
-- 4. Backup tables: only products_backup_20261230 kept; the 3 small ones removed; no API access to it.

-- ---------------------------------------------------------------- 1. bill number blocks
create table if not exists public.bill_blocks (
  id bigserial primary key,
  device_id text not null,
  start_no integer not null,
  end_no integer not null check (end_no >= start_no),
  created_at timestamptz not null default now()
);
alter table public.bill_blocks enable row level security;
revoke all on public.bill_blocks from anon, authenticated;

create or replace function public._next_bill_block(p_device text, p_size integer)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
declare
  v_size integer := least(greatest(coalesce(p_size, 100), 20), 500);
  v_max integer;
  v_start integer;
  v_end integer;
begin
  if coalesce(length(p_device), 0) < 8 then raise exception 'BAD_DEVICE'; end if;
  -- one phone at a time, so two phones can never be given the same block
  perform pg_advisory_xact_lock(hashtext('bill_block_alloc'));
  select greatest(
    coalesce((select max(regexp_replace(bill_no, '^.*-', '')::integer) from pos_bills
              where regexp_replace(bill_no, '^.*-', '') ~ '^[0-9]{1,9}$'), 0),
    coalesce((select max(end_no) from bill_blocks), 0)) into v_max;
  v_start := v_max + 1;
  v_end := v_start + v_size - 1;
  insert into bill_blocks (device_id, start_no, end_no) values (p_device, v_start, v_end);
  return jsonb_build_object('start', v_start, 'end', v_end);
end
$function$;
revoke all on function public._next_bill_block(text, integer) from public, anon, authenticated;

create or replace function public.owner_bill_block(p_code text, p_device text, p_size integer default 100)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
begin
  perform _owner_ok(p_code);
  return _next_bill_block(p_device, p_size);
end
$function$;
revoke all on function public.owner_bill_block(text, text, integer) from public;
grant execute on function public.owner_bill_block(text, text, integer) to anon, authenticated;

-- ---------------------------------------------------------------- 2. staff location: last position only
create or replace function public.staff_location(p_token text, p_device text, p_lat double precision, p_lng double precision,
                                                 p_acc real, p_battery integer, p_status text)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
declare
  u staff_app_users%rowtype;
  v_status text := coalesce(nullif(p_status, ''), 'ok');
  v_battery integer := least(greatest(coalesce(p_battery, 0), 0), 100);
begin
  u := _staff_session(p_token, p_device);
  if v_status not in ('ok', 'gps_off', 'no_permission') then v_status := 'ok'; end if;
  if not _staff_in_hours() then
    return jsonb_build_object('ok', true, 'saved', false, 'hours', _staff_conf(u.staff_id));
  end if;
  if v_status = 'ok' and (p_lat is null or p_lng is null or p_lat not between -90 and 90 or p_lng not between -180 and 180) then
    raise exception 'BAD_LOCATION';
  end if;
  -- no history is written any more: only the last position of the staff member is kept (one row, overwritten)
  update staff_app_users set last_status = v_status, last_at = now(), last_battery = v_battery,
     last_lat = case when v_status = 'ok' then p_lat else last_lat end,
     last_lng = case when v_status = 'ok' then p_lng else last_lng end,
     last_acc = case when v_status = 'ok' then p_acc else last_acc end
   where staff_id = u.staff_id;
  return jsonb_build_object('ok', true, 'saved', true, 'hours', _staff_conf(u.staff_id));
end
$function$;
revoke all on function public.staff_location(text, text, double precision, double precision, real, integer, text) from public;
grant execute on function public.staff_location(text, text, double precision, double precision, real, integer, text) to anon, authenticated;

-- ---------------------------------------------------------------- 3. remove the old location history (run once)
truncate table public.staff_locations;

-- ---------------------------------------------------------------- 4. backup tables
drop table if exists public.products_backup_1030, public.products_backup_1230, public.repair_backup_20261231;
revoke all on public.products_backup_20261230 from anon, authenticated;
