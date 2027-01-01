-- Owner update 48: incremental sync, staff location history kept small, Supabase security and speed fixes.
-- Run once in Supabase SQL Editor (already applied to project rvufigsdclnzelmepigb on 1 Jan 2027). Safe to run again.
-- Needs owner_update_47 (audit triggers) for the audit part; the rest stands alone.

-- STEP 1: updated_at on every owner list, kept by a trigger, so a list can be read "changed since"
alter table public.owner_purchase_bills add column if not exists updated_at timestamptz not null default now();
alter table public.owner_supplier_payments add column if not exists updated_at timestamptz not null default now();
alter table public.owner_customer_payments add column if not exists updated_at timestamptz not null default now();

create or replace function public._touch_updated_at() returns trigger language plpgsql set search_path = public as $$
begin new.updated_at := now(); return new; end $$;

do $$ declare t text; begin
  foreach t in array array['orders','customers','owner_customers','owner_suppliers','owner_staff','owner_purchase_bills','owner_supplier_payments','owner_customer_payments'] loop
    execute format('drop trigger if exists %I on public.%I', t || '_touch', t);
    execute format('create trigger %I before insert or update on public.%I for each row execute function public._touch_updated_at()', t || '_touch', t);
  end loop;
end $$;

-- STEP 2: one small call tells the phone which lists changed (the owner app asks once a minute while it is open)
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
    'transport', (select max(updated_at) from purchase_transport)
  );
end $$;

-- STEP 3: the list pages take an optional p_since (old apps that do not send it get the full list, as before)
drop function if exists public.owner_list_orders_page(text, text, integer);
create or replace function public.owner_list_orders_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof orders language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from orders
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_customers_page(text, text, integer);
create or replace function public.owner_list_customers_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof customers language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from customers
  where mobile::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by mobile::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_pos_customers_page(text, text, integer);
create or replace function public.owner_list_pos_customers_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_customers language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_customers
  where mobile::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by mobile::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_suppliers_page(text, text, integer);
create or replace function public.owner_list_suppliers_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_suppliers language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_suppliers
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_staff_page(text, text, integer);
create or replace function public.owner_list_staff_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_staff language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_staff
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_purchases_page(text, text, integer);
create or replace function public.owner_list_purchases_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_purchase_bills language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_purchase_bills
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_supplier_payments_page(text, text, integer);
create or replace function public.owner_list_supplier_payments_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_supplier_payments language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_supplier_payments
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

drop function if exists public.owner_list_customer_payments_page(text, text, integer);
create or replace function public.owner_list_customer_payments_page(p_code text, p_after text default '', p_limit integer default 500, p_since timestamptz default null)
returns setof owner_customer_payments language plpgsql security definer set search_path = public as $$
begin perform _owner_ok(p_code); return query select * from owner_customer_payments
  where id::text > coalesce(p_after, '') and (p_since is null or updated_at > p_since)
  order by id::text limit least(greatest(coalesce(p_limit, 500), 1), 500); end $$;

-- STEP 4: staff location. The live position always goes to the staff row (so "Map" shows it).
-- History gets a row only for a real change: moved 15 m or more, a status change, or one point every 5 minutes while standing still.
create or replace function public.staff_location(p_token text, p_device text, p_lat double precision,
  p_lng double precision, p_acc real, p_battery integer, p_status text) returns jsonb
language plpgsql security definer set search_path = public as $$
declare
  u staff_app_users%rowtype;
  v_last staff_locations%rowtype;
  v_has_last boolean;
  v_status text := coalesce(nullif(p_status, ''), 'ok');
  v_iv integer;
  v_battery integer := least(greatest(coalesce(p_battery, 0), 0), 100);
  v_dist double precision := 0;
  v_store boolean := true;
begin
  u := _staff_session(p_token, p_device);
  if v_status not in ('ok', 'gps_off', 'no_permission') then v_status := 'ok'; end if;
  if not _staff_in_hours() then
    return jsonb_build_object('ok', true, 'saved', false, 'hours', _staff_conf(u.staff_id));
  end if;
  if v_status = 'ok' and (p_lat is null or p_lng is null or p_lat not between -90 and 90 or p_lng not between -180 and 180) then
    raise exception 'BAD_LOCATION';
  end if;
  v_iv := coalesce(u.interval_sec, (select interval_sec from staff_app_settings where id = 1), 600);
  select * into v_last from staff_locations where staff_id = u.staff_id order by at desc limit 1;
  v_has_last := found;
  -- not more often than half the chosen interval
  if v_has_last and v_last.at > now() - make_interval(secs => greatest(v_iv * 0.5, 5)) then
    return jsonb_build_object('ok', true, 'saved', false, 'hours', _staff_conf(u.staff_id));
  end if;
  if v_has_last and v_status = 'ok' and v_last.status = 'ok' then
    v_dist := sqrt(power((p_lat - v_last.lat) * 111320, 2)
                 + power((p_lng - v_last.lng) * 111320 * cos(radians(p_lat)), 2));
  end if;
  if v_has_last then
    if v_status = 'ok' and v_last.status = 'ok' and v_last.at > now() - interval '5 minutes' and v_dist < 15 then
      v_store := false;
    elsif v_status <> 'ok' and v_last.status = v_status and v_last.at > now() - interval '10 minutes' then
      v_store := false;
    end if;
  end if;
  if v_store then
    insert into staff_locations (staff_id, lat, lng, acc, battery, status)
    values (u.staff_id, case when v_status = 'ok' then p_lat end, case when v_status = 'ok' then p_lng end, p_acc, v_battery, v_status);
    delete from staff_locations where at < now() - interval '60 days';
  end if;
  update staff_app_users set last_status = v_status, last_at = now(), last_battery = v_battery,
     last_lat = case when v_status = 'ok' then p_lat else last_lat end,
     last_lng = case when v_status = 'ok' then p_lng else last_lng end,
     last_acc = case when v_status = 'ok' then p_acc else last_acc end
   where staff_id = u.staff_id;
  return jsonb_build_object('ok', true, 'saved', v_store, 'hours', _staff_conf(u.staff_id));
end $$;

-- index for the 60-day cleanup (it ran a full table scan on every location save)
create index if not exists staff_locations_at_idx on public.staff_locations (at);

-- STEP 5: security and speed (Supabase advisor)
-- helper functions are internal: only other server functions and triggers call them, never the apps
do $$ declare r record; begin
  for r in select p.oid::regprocedure as sig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
           where n.nspname = 'public' and p.proname like '\_%' and p.proname <> '_is_admin' loop
    execute 'revoke all on function ' || r.sig || ' from public, anon, authenticated';
  end loop;
end $$;
alter function public._staff_hash(text) set search_path = public, pg_temp;
alter function public._staff_num(text) set search_path = public, pg_temp;
alter table public.repair_backup_20261231 enable row level security;
alter policy "admin reads own row" on public.admin_users using ((select auth.uid()) = id);
alter policy "site settings admin write" on public.site_settings
  using (exists (select 1 from admin_users a where a.id = (select auth.uid()) and coalesce(a.active, true)))
  with check (exists (select 1 from admin_users a where a.id = (select auth.uid()) and coalesce(a.active, true)));
create index if not exists customer_sessions_customer_id_idx on public.customer_sessions (customer_id);
