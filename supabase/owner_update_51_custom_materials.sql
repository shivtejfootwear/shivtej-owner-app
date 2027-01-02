-- =====================================================================
-- OWNER APP UPDATE 51: custom materials (Add Item "+ Add custom") kept on the server
--  A material the owner adds is saved here, so every phone gets it (only the new rows are read).
--  The built-in materials (Soft material, PU, Leather, Rubber, TPR, Hard (stiff)) stay in the app.
-- Safe to run again. It only ADDS one table, two functions and one key in owner_sync_marks.
-- The last result line says "OK: update 51 is installed ...".
-- =====================================================================

-- STEP 1: the custom materials. A name is kept once (any letter case).
create table if not exists public.owner_custom_materials (
  id          text primary key,
  name        text not null check (char_length(btrim(name)) between 1 and 40),
  name_key    text generated always as (lower(btrim(name))) stored,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create unique index if not exists owner_custom_materials_name_key on public.owner_custom_materials (name_key);
alter table public.owner_custom_materials enable row level security;

drop trigger if exists owner_custom_materials_touch on public.owner_custom_materials;
create trigger owner_custom_materials_touch before insert or update on public.owner_custom_materials
  for each row execute function public._touch_updated_at();

-- STEP 2: add one material. The same name sent again (or by another phone) gives back the row that is already there.
create or replace function public.owner_add_material(p_code text, p jsonb) returns jsonb
language plpgsql security definer set search_path = public as $$
declare
  v_id text := left(coalesce(p->>'id', ''), 64);
  v_name text := btrim(coalesce(p->>'name', ''));
  r public.owner_custom_materials%rowtype;
begin
  perform _owner_ok(p_code);
  if v_id = '' or char_length(v_name) < 1 or char_length(v_name) > 40 then
    raise exception 'INVALID_MATERIAL';
  end if;
  insert into public.owner_custom_materials (id, name) values (v_id, v_name)
  on conflict do nothing;
  select * into r from public.owner_custom_materials where name_key = lower(v_name);
  return jsonb_build_object('ok', true, 'id', r.id, 'name', r.name, 'updated_at', r.updated_at);
end $$;

-- STEP 3: the list, in pages, only the rows changed after p_since (the phone keeps its own time mark)
create or replace function public.owner_list_materials_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof public.owner_custom_materials language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select * from public.owner_custom_materials
    where id > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
    order by id
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- STEP 4: one small call tells the other phones that the material list changed (same as the other lists)
create or replace function public.owner_sync_marks(p_code text) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return jsonb_build_object(
    'orders', (select max(updated_at) from orders),
    'customers', (select max(updated_at) from customers),
    'pos_customers', (select max(updated_at) from owner_customers),
    'suppliers', (select max(updated_at) from owner_suppliers),
    'staff', (select max(updated_at) from owner_staff),
    'purchases', (select max(updated_at) from owner_purchase_bills),
    'supplier_payments', (select max(updated_at) from owner_supplier_payments),
    'customer_payments', (select max(updated_at) from owner_customer_payments),
    'bills', (select max(updated_at) from pos_bills),
    'products', (select max(updated_at) from products),
    'product_deletes', (select max(deleted_at) from products_tombstones),
    'stock_log', (select max(id) from stock_log),
    'returns', (select max(created_at) from returns_log),
    'settings', (select max(updated_at) from owner_shop_settings),
    'size_presets', (select max(updated_at) from owner_size_presets),
    'category_tree', (select max(updated_at) from owner_category_tree),
    'day_close', (select max(updated_at) from day_close),
    'transport', (select max(updated_at) from purchase_transport),
    'custom_materials', (select max(updated_at) from owner_custom_materials)
  );
end $$;

-- STEP 5: only the owner functions are callable from the app
revoke all on function public.owner_add_material(text,jsonb)                    from public;
revoke all on function public.owner_list_materials_page(text,text,integer,timestamptz) from public;
grant execute on function public.owner_add_material(text,jsonb)                    to anon, authenticated;
grant execute on function public.owner_list_materials_page(text,text,integer,timestamptz) to anon, authenticated;

-- STEP 6: check (the last line says whether everything is in place)
select case
         when to_regclass('public.owner_custom_materials') is not null
          and to_regprocedure('public.owner_add_material(text,jsonb)') is not null
          and to_regprocedure('public.owner_list_materials_page(text,text,integer,timestamptz)') is not null
         then 'OK: update 51 is installed (custom materials on the server).'
         else 'PROBLEM: update 51 is incomplete - send a screenshot of the error above.'
       end as status;
