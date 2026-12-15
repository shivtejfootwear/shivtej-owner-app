-- =====================================================================
-- Owner update 32: Website MRP switch
-- For the brands ON in the switch, the WEBSITE shows the selling price as the MRP (no strike-through,
-- no % OFF). Offline store, POS bills and the owner app keep the real MRP. Run once in Supabase SQL Editor.
-- =====================================================================

-- STEP 1: the switch list (one row per brand, brand in capitals) --------------------
create table if not exists public.site_brand_mrp (
  brand      text primary key,
  in_switch  boolean not null default false,
  updated_at timestamptz not null default now()
);
alter table public.site_brand_mrp enable row level security;   -- no policy: only the functions below read it

-- STEP 2: owner app reads the list: every brand with its active product count --------
create or replace function public.owner_list_mrp_switch(p_code text)
returns table (brand text, product_count int, in_switch boolean)
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query
    with b as (
      select upper(trim(pr.brand)) as nb, count(*)::int as n
        from products pr
       where coalesce(pr.active, true) and trim(coalesce(pr.brand, '')) <> ''
       group by 1)
    select b.nb, b.n, coalesce(s.in_switch, false)
      from b left join site_brand_mrp s on s.brand = b.nb
     order by b.nb;
end $$;

-- STEP 3: owner app turns a brand ON (true) or OFF (false) -------------------------------
create or replace function public.owner_set_mrp_switch(p_code text, p_brand text, p_on boolean)
returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  insert into site_brand_mrp (brand, in_switch, updated_at)
  values (upper(trim(p_brand)), p_on, now())
  on conflict (brand) do update set in_switch = excluded.in_switch, updated_at = now();
end $$;

-- STEP 4: the website product list. For a brand ON in the switch: mrp = price (also for each size's own MRP)
create or replace function public.site_list_products() returns setof public.products
language plpgsql security definer set search_path = public stable as $$
declare r products%rowtype;
begin
  for r in select * from products where coalesce(active, true) is true loop
    if exists (select 1 from site_brand_mrp b
                where b.in_switch and b.brand = upper(trim(coalesce(r.brand, '')))) then
      r.mrp := r.price;
      r.colours := (
        select coalesce(jsonb_agg(
                 jsonb_set(c.val, '{sizes}', coalesce((
                   select jsonb_agg(
                            case when coalesce(nullif(s.val->>'price', ''), '0')::numeric > 0
                                 then jsonb_set(s.val, '{mrp}', s.val->'price')
                                 else s.val end
                            order by s.ord)
                     from jsonb_array_elements(coalesce(c.val->'sizes', '[]'::jsonb)) with ordinality as s(val, ord)
                 ), '[]'::jsonb))
                 order by c.ord), '[]'::jsonb)
          from jsonb_array_elements(coalesce(r.colours, '[]'::jsonb)) with ordinality as c(val, ord));
    end if;
    return next r;
  end loop;
  return;
end $$;

-- STEP 5: permissions ---------------------------------------------------------------
revoke all on function public.owner_list_mrp_switch(text)            from public;
revoke all on function public.owner_set_mrp_switch(text,text,boolean) from public;
grant execute on function public.owner_list_mrp_switch(text)            to anon, authenticated;
grant execute on function public.owner_set_mrp_switch(text,text,boolean) to anon, authenticated;
grant execute on function public.site_list_products()                   to anon, authenticated;

-- STEP 6: the website reads the list of brands ON (used to write "MRP" before the price) -----
create or replace function public.site_mrp_switch_brands() returns text[]
language sql security definer set search_path = public stable as $$
  select coalesce(array_agg(brand order by brand), '{}'::text[]) from site_brand_mrp where in_switch
$$;
grant execute on function public.site_mrp_switch_brands() to anon, authenticated;
