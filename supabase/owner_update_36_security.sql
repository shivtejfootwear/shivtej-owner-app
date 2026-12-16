-- =====================================================================
-- owner_update_36_security.sql  (run in Supabase SQL Editor, step by step)
-- 1. owner code is stored with bcrypt (slow, salted) instead of plain SHA-256
-- 2. every wrong owner code waits 2 seconds (slows down guessing)
-- 3. a wrong code is written to the Postgres log (Supabase > Logs), visible to you only
-- 4. backup tables with customer data get Row Level Security and no public access
-- Nothing is deleted. The owner app keeps working with the NEW code after step 5.
-- =====================================================================

-- STEP 1: password hashing extension (free, built into Supabase)
create extension if not exists pgcrypto;

-- STEP 2: new column for the bcrypt hash of the owner code
alter table public.owner_secret add column if not exists owner_bcrypt text;

-- STEP 3: the owner code check (replaces the old one)
create or replace function public._owner_ok(p_code text) returns void
language plpgsql security definer set search_path = public, extensions as $$
declare
  v_bc  text;
  v_sha text;
  v_ok  boolean := false;
begin
  select owner_bcrypt, code_hash into v_bc, v_sha from public.owner_secret where id = 1;
  if v_bc is not null then
    v_ok := crypt(coalesce(p_code, ''), v_bc) = v_bc;
  elsif v_sha is not null then
    v_ok := encode(sha256(convert_to(coalesce(p_code, ''), 'utf8')), 'hex') = v_sha;
  end if;
  if not v_ok then
    perform pg_sleep(2);                                   -- a wrong guess waits 2 seconds
    raise log 'OWNER_BAD_CODE: wrong owner code at %', now();   -- shows in Supabase > Logs
    raise exception 'INVALID_OWNER_CODE' using errcode = '28000';
  end if;
end $$;

revoke all on function public._owner_ok(text) from public;

-- STEP 4: lock the old default code out (its hash is replaced, so CHANGE-ME-1234 stops working)
-- (no action here; step 5 does it together with your new code)

-- STEP 5: set YOUR NEW OWNER CODE. Replace PASTE-NEW-CODE-HERE with your own code (12 or more characters).
-- Use letters, digits and dashes, e.g. a long phrase you can type easily. Then press RUN.
do $$
declare
  new_code text := 'PASTE-NEW-CODE-HERE';
begin
  if new_code = 'PASTE-NEW-CODE-HERE' then raise exception 'Replace the placeholder with your own code first'; end if;
  if length(new_code) < 12 then raise exception 'Code too short: use at least 12 characters'; end if;
  update public.owner_secret
     set owner_bcrypt = crypt(new_code, gen_salt('bf', 10)),
         code_hash    = 'BCRYPT-IN-USE'
   where id = 1;
end $$;

-- STEP 6: backup tables with customer data: turn on Row Level Security, block the public keys
do $$
declare r record;
begin
  for r in select tablename from pg_tables where schemaname = 'online_test_backup' loop
    execute format('alter table online_test_backup.%I enable row level security', r.tablename);
  end loop;
end $$;

do $$
begin
  if exists (select 1 from pg_namespace where nspname = 'online_test_backup') then
    execute 'revoke all on schema online_test_backup from anon, authenticated';
    execute 'revoke all on all tables in schema online_test_backup from anon, authenticated';
  end if;
end $$;

-- STEP 7: checks (read only)
-- 7a. must be FALSE (false = the old default code does not work any more)
select code_hash = encode(sha256(convert_to('CHANGE-ME-1234', 'utf8')), 'hex') as default_code_still_active
  from public.owner_secret where id = 1;

-- 7b. must show rowsecurity = true for every table
select tablename, rowsecurity from pg_tables where schemaname = 'online_test_backup';
