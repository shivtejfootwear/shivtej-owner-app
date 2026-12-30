-- Owner app: products changed since a time.
-- The app downloads the full product list only at 9:00 and 18:00; between those it asks for the changed rows only.
-- Adds only: an index, a trigger that stamps updated_at, and one new function. Nothing is deleted.

-- 1) index so the "changed since" question is quick
create index if not exists products_updated_at_idx on public.products (updated_at);

-- 2) every insert or update stamps updated_at with server time, also writes that do not set it themselves
create or replace function public.products_touch_updated_at() returns trigger
language plpgsql set search_path = public as $$
begin
  new.updated_at := now();
  return new;
end $$;

drop trigger if exists products_touch_updated_at on public.products;
create trigger products_touch_updated_at
  before insert or update on public.products
  for each row execute function public.products_touch_updated_at();

-- 3) the rows changed after p_since (same owner check as owner_list_products)
create or replace function public.owner_list_products_since(p_code text, p_since timestamptz)
returns setof public.products
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select * from products where updated_at > p_since;
end $$;

revoke all on function public.owner_list_products_since(text, timestamptz) from public;
grant execute on function public.owner_list_products_since(text, timestamptz) to anon, authenticated;
