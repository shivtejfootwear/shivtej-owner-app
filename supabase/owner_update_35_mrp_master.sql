-- =====================================================================
-- Owner update 35: Website MRP switch ON / OFF (master switch)
-- ON  (default): the brands in the switch show the selling price as MRP on the website.
-- OFF: the website shows the normal MRP for every brand. The brand list is kept, so turning ON
--      brings the same brands back. Discounts (owner_update_33) work the same in both cases.
-- Run once in Supabase SQL Editor, after owner_update_32, 33 and 34.
-- The last result line says "mrp master ready".
-- =====================================================================

-- STEP 1: the master switch (one row only) -----------------------------------------
create table if not exists public.site_mrp_master (
  id         int primary key check (id = 1),
  is_on      boolean not null default true,
  updated_at timestamptz not null default now()
);
insert into public.site_mrp_master (id, is_on) values (1, true) on conflict (id) do nothing;
alter table public.site_mrp_master enable row level security;   -- no policy: only the functions read it

-- STEP 2: owner app reads the master switch -----------------------------------------
create or replace function public.owner_get_mrp_master(p_code text) returns boolean
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return coalesce((select is_on from site_mrp_master where id = 1), true);
end $$;

-- STEP 3: owner app turns the master switch ON (true) or OFF (false) --------------------
create or replace function public.owner_set_mrp_master(p_code text, p_on boolean) returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  insert into site_mrp_master (id, is_on, updated_at) values (1, p_on, now())
  on conflict (id) do update set is_on = excluded.is_on, updated_at = now();
end $$;

-- STEP 4: the website reads the brands ON (empty when the master switch is OFF) ------------
create or replace function public.site_mrp_switch_brands() returns text[]
language sql security definer set search_path = public stable as $$
  select case when coalesce((select is_on from site_mrp_master where id = 1), true)
    then coalesce((select array_agg(brand order by brand) from site_brand_mrp where in_switch), '{}'::text[])
    else '{}'::text[] end
$$;

-- STEP 5: website product list. Same as owner_update_33, but the switch counts only when the master is ON
create or replace function public.site_list_products() returns setof public.products
language plpgsql security definer set search_path = public stable as $$
declare r products%rowtype; v_disc numeric; v_sw boolean; v_sp numeric;
        v_master boolean := coalesce((select is_on from site_mrp_master where id = 1), true);
begin
  for r in select * from products where coalesce(active, true) is true loop
    v_disc := (select d.pct from site_brand_discount d where d.brand = upper(trim(coalesce(r.brand, ''))));
    v_sw := v_master and exists (select 1 from site_brand_mrp b where b.in_switch and b.brand = upper(trim(coalesce(r.brand, ''))));
    if v_disc is not null or v_sw then
      r.mrp := r.price;                       -- selling price shown as MRP
    end if;
    if v_disc is not null then
      r.price := round(coalesce(r.price, 0) * (100 - v_disc) / 100, 2);
    end if;
    if v_disc is not null or v_sw then
      r.colours := (
        select coalesce(jsonb_agg(
                 jsonb_set(c.val, '{sizes}', coalesce((
                   select jsonb_agg(
                            case when coalesce(nullif(s.val->>'price', ''), '0')::numeric > 0 then
                              case when v_disc is not null then
                                jsonb_set(jsonb_set(s.val, '{mrp}', s.val->'price'), '{price}',
                                  to_jsonb(round((s.val->>'price')::numeric * (100 - v_disc) / 100, 2)))
                              else jsonb_set(s.val, '{mrp}', s.val->'price') end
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

-- STEP 6: permissions ---------------------------------------------------------------------
revoke all on function public.owner_get_mrp_master(text)        from public;
revoke all on function public.owner_set_mrp_master(text, boolean) from public;
grant execute on function public.owner_get_mrp_master(text)        to anon, authenticated;
grant execute on function public.owner_set_mrp_master(text, boolean) to anon, authenticated;
grant execute on function public.site_mrp_switch_brands()          to anon, authenticated;
grant execute on function public.site_list_products()              to anon, authenticated;

select 'mrp master ready' as result;
