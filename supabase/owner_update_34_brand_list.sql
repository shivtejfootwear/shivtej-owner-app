-- =====================================================================
-- Owner update 34: Website brand list
-- The website shows only the brands chosen here (in this order). "Show more" shows all brands.
-- Run once in Supabase SQL Editor.
-- =====================================================================

-- STEP 1: the chosen brands, in order (brand in capitals) ----------------------------
create table if not exists public.site_brand_list (
  brand      text primary key,
  sort_order int not null,
  updated_at timestamptz not null default now()
);
alter table public.site_brand_list enable row level security;   -- no policy: only the functions read it

-- STEP 2: owner app reads every brand with its active product count and its place in the list ---
create or replace function public.owner_list_brand_list(p_code text)
returns table (brand text, product_count int, sort_order int)
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    with b as (
      select upper(trim(pr.brand)) as nb, count(*)::int as n
        from products pr
       where coalesce(pr.active, true) and trim(coalesce(pr.brand, '')) <> ''
       group by 1)
    select b.nb, b.n, l.sort_order
      from b left join site_brand_list l on l.brand = b.nb
     order by l.sort_order nulls last, b.nb;
end $$;

-- STEP 3: owner app saves the list (the whole list at once; the order of the array is the order shown) ---
create or replace function public.owner_save_brand_list(p_code text, p_brands jsonb)
returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  delete from site_brand_list;
  insert into site_brand_list (brand, sort_order, updated_at)
  select distinct on (upper(trim(x.v))) upper(trim(x.v)), x.ord::int, now()
    from jsonb_array_elements_text(coalesce(p_brands, '[]'::jsonb)) with ordinality as x(v, ord)
   where trim(x.v) <> ''
   order by upper(trim(x.v)), x.ord;
end $$;

-- STEP 4: the website reads the chosen brands in order -------------------------------
create or replace function public.site_brand_list() returns text[]
language sql security definer set search_path = public stable as $$
  select coalesce(array_agg(brand order by sort_order), '{}'::text[]) from site_brand_list
$$;

-- STEP 5: permissions ------------------------------------------------------------------
revoke all on function public.owner_list_brand_list(text)        from public;
revoke all on function public.owner_save_brand_list(text, jsonb) from public;
grant execute on function public.owner_list_brand_list(text)        to anon, authenticated;
grant execute on function public.owner_save_brand_list(text, jsonb) to anon, authenticated;
grant execute on function public.site_brand_list()                   to anon, authenticated;
