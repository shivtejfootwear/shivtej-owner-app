-- =====================================================================
-- Owner app: full lists are read in pages (run once; safe to run again)
--
-- Why: the server gives at most 1000 rows per call and cuts the rest
-- without an error. The product list was cut at 1000, and the phone then
-- removed the 30 products it did not get. These functions give the same
-- rows in pages of up to 500. They change no data.
-- =====================================================================

-- STEP 1: the paged functions (the same rows as the old lists, read a page at a time)

-- products (all, or only those changed after p_since)
create or replace function public.owner_list_products_page(
  p_code text, p_since timestamptz default null, p_after text default '', p_limit int default 500)
returns setof public.products
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from products
    where (p_since is null or updated_at > p_since)
      and id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- bills (all, or only those changed after p_since)
create or replace function public.owner_list_bills_page(
  p_code text, p_since timestamptz default null, p_after text default '', p_limit int default 500)
returns setof public.pos_bills
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from pos_bills
    where (p_since is null or updated_at > p_since)
      and id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- orders
create or replace function public.owner_list_orders_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.orders
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from orders
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- customers (key: mobile)
create or replace function public.owner_list_customers_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.customers
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from customers
    where mobile::text > coalesce(p_after, '')
    order by mobile::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- returns (bills and returns together show which pieces are still out)
create or replace function public.owner_list_returns_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.returns_log
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from returns_log
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- staff
create or replace function public.owner_list_staff_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_staff
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_staff
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- POS customers (key: mobile)
create or replace function public.owner_list_pos_customers_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_customers
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_customers
    where mobile::text > coalesce(p_after, '')
    order by mobile::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- suppliers
create or replace function public.owner_list_suppliers_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_suppliers
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_suppliers
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- purchase bills
create or replace function public.owner_list_purchases_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_purchase_bills
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_purchase_bills
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- supplier payments
create or replace function public.owner_list_supplier_payments_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_supplier_payments
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_supplier_payments
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- customer payments
create or replace function public.owner_list_customer_payments_page(
  p_code text, p_after text default '', p_limit int default 500)
returns setof public.owner_customer_payments
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    select * from owner_customer_payments
    where id::text > coalesce(p_after, '')
    order by id::text
    limit least(greatest(coalesce(p_limit, 500), 1), 500);
end $$;

-- STEP 2: same access rules as the other owner functions
revoke all on function public.owner_list_products_page(text, timestamptz, text, int)  from public;
revoke all on function public.owner_list_bills_page(text, timestamptz, text, int)     from public;
revoke all on function public.owner_list_orders_page(text, text, int)                 from public;
revoke all on function public.owner_list_customers_page(text, text, int)              from public;
revoke all on function public.owner_list_returns_page(text, text, int)                from public;
revoke all on function public.owner_list_staff_page(text, text, int)                  from public;
revoke all on function public.owner_list_pos_customers_page(text, text, int)          from public;
revoke all on function public.owner_list_suppliers_page(text, text, int)              from public;
revoke all on function public.owner_list_purchases_page(text, text, int)              from public;
revoke all on function public.owner_list_supplier_payments_page(text, text, int)      from public;
revoke all on function public.owner_list_customer_payments_page(text, text, int)      from public;
grant execute on function public.owner_list_products_page(text, timestamptz, text, int) to anon, authenticated;
grant execute on function public.owner_list_bills_page(text, timestamptz, text, int)    to anon, authenticated;
grant execute on function public.owner_list_orders_page(text, text, int)                to anon, authenticated;
grant execute on function public.owner_list_customers_page(text, text, int)             to anon, authenticated;
grant execute on function public.owner_list_returns_page(text, text, int)               to anon, authenticated;
grant execute on function public.owner_list_staff_page(text, text, int)                 to anon, authenticated;
grant execute on function public.owner_list_pos_customers_page(text, text, int)         to anon, authenticated;
grant execute on function public.owner_list_suppliers_page(text, text, int)             to anon, authenticated;
grant execute on function public.owner_list_purchases_page(text, text, int)             to anon, authenticated;
grant execute on function public.owner_list_supplier_payments_page(text, text, int)     to anon, authenticated;
grant execute on function public.owner_list_customer_payments_page(text, text, int)     to anon, authenticated;

-- STEP 3: check. Expect 11 rows, one for each name.
select proname as installed
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname like 'owner_list_%_page'
order by proname;
