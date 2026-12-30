-- =====================================================================
-- OWNER APP UPDATE: every change reaches every phone
--   1) a bill's last change time (updated_at), so bill changes and deletes can be asked for "since" a time
--   2) a tombstone list: a deleted product leaves a record here, so other phones learn about the delete
--   3) two new owner functions that return these changes
-- Run ONCE in Supabase > SQL Editor. It only ADDS columns, a table, triggers and functions.
-- It deletes and changes NO data. Existing functions, the website and the staff app are not changed.
-- Expects: owner_app_setup.sql (for _owner_ok, pos_bills), owner_update_products_since.sql (for products.updated_at).
-- =====================================================================

-- STEP 1: the bill's last change time
alter table public.pos_bills add column if not exists updated_at timestamptz;
-- existing bills: last change = when they were made (done BEFORE the trigger below exists)
update public.pos_bills set updated_at = coalesce(created_at, now()) where updated_at is null;
alter table public.pos_bills alter column updated_at set default now();
alter table public.pos_bills alter column updated_at set not null;
create index if not exists pos_bills_updated_at_idx on public.pos_bills (updated_at);

create or replace function public.pos_bills_touch_updated_at() returns trigger
language plpgsql set search_path = public as $$
begin
  new.updated_at := now();   -- every insert or change of a bill (sale, delete, restore, edit) gets a fresh time
  return new;
end $$;

drop trigger if exists pos_bills_touch_updated_at on public.pos_bills;
create trigger pos_bills_touch_updated_at
  before insert or update on public.pos_bills
  for each row execute function public.pos_bills_touch_updated_at();

-- STEP 2: product tombstones (a record that a product was deleted)
create table if not exists public.products_tombstones (
  id          text primary key,
  deleted_at  timestamptz not null default now()
);
alter table public.products_tombstones enable row level security;   -- no policy: only the functions below read it
revoke all on public.products_tombstones from anon, authenticated;

-- a product row that is deleted (recycle bin, or any other delete) leaves a tombstone
create or replace function public.products_tombstone_on_delete() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.products_tombstones (id, deleted_at) values (old.id::text, now())
  on conflict (id) do update set deleted_at = excluded.deleted_at;
  return old;
end $$;

-- a product that comes back (restore from the recycle bin) loses its tombstone
create or replace function public.products_tombstone_clear_on_insert() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  delete from public.products_tombstones where id = new.id::text;
  return new;
end $$;

revoke all on function public.products_tombstone_on_delete() from public;
revoke all on function public.products_tombstone_clear_on_insert() from public;
revoke all on function public.pos_bills_touch_updated_at() from public;

drop trigger if exists products_tombstone_on_delete on public.products;
create trigger products_tombstone_on_delete
  after delete on public.products
  for each row execute function public.products_tombstone_on_delete();

drop trigger if exists products_tombstone_clear_on_insert on public.products;
create trigger products_tombstone_clear_on_insert
  after insert on public.products
  for each row execute function public.products_tombstone_clear_on_insert();

-- STEP 3: the two owner functions the phone will call
-- bills changed since a time (no 2000 limit: the phone asks only for what changed)
create or replace function public.owner_list_bills_since(p_code text, p_since timestamptz)
returns setof public.pos_bills
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select b.* from public.pos_bills b where b.updated_at > p_since order by b.updated_at;
end $$;

-- products deleted since a time
create or replace function public.owner_list_product_deletes_since(p_code text, p_since timestamptz)
returns table (product_id text, removed_at timestamptz)
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select t.id, t.deleted_at from public.products_tombstones t
               where t.deleted_at > p_since order by t.deleted_at;
end $$;

revoke all on function public.owner_list_bills_since(text, timestamptz) from public;
revoke all on function public.owner_list_product_deletes_since(text, timestamptz) from public;
grant execute on function public.owner_list_bills_since(text, timestamptz) to anon, authenticated;
grant execute on function public.owner_list_product_deletes_since(text, timestamptz) to anon, authenticated;

-- STEP 4: check (the result says whether everything is in place)
select case
         when exists (select 1 from information_schema.columns
                       where table_schema = 'public' and table_name = 'pos_bills' and column_name = 'updated_at')
          and to_regclass('public.products_tombstones') is not null
          and to_regprocedure('public.owner_list_bills_since(text,timestamptz)') is not null
          and to_regprocedure('public.owner_list_product_deletes_since(text,timestamptz)') is not null
         then 'OK: sync update is installed (bill change times, product delete records, new owner functions).'
         else 'PROBLEM: sync update is incomplete - send a screenshot of the error above.'
       end as status;
