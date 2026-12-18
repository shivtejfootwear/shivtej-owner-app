-- =====================================================================
-- Owner update 40
-- (1) Website brands: Save from the owner app did not keep the list
--     (Supabase refuses "delete" without a WHERE), so the website showed all brands.
-- (2) Transport details of purchase bills (transport, LR no., received date, parcels, freight, note, LR photo).
-- Safe to run again. Run once in Supabase SQL Editor.
-- =====================================================================

-- (1) brand list save, fixed
create or replace function public.owner_save_brand_list(p_code text, p_brands jsonb)
returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  delete from site_brand_list where true;
  insert into site_brand_list (brand, sort_order, updated_at)
  select distinct on (upper(trim(x.v))) upper(trim(x.v)), x.ord::int, now()
    from jsonb_array_elements_text(coalesce(p_brands, '[]'::jsonb)) with ordinality as x(v, ord)
   where trim(x.v) <> ''
   order by upper(trim(x.v)), x.ord;
end $$;

-- (2) transport of purchase bills
create table if not exists public.purchase_transport (
  id          text primary key,
  supplier_id text not null default '',
  purchase_id text not null default '',
  received_on date,
  data        jsonb not null default '{}'::jsonb,
  deleted     boolean not null default false,
  updated_at  timestamptz not null default now()
);
alter table public.purchase_transport enable row level security;   -- no policy: only the functions below

create or replace function public.owner_save_transport(p_code text, p_id text, p_supplier text, p_purchase text, p_received text, p_data jsonb, p_deleted boolean)
returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  insert into purchase_transport (id, supplier_id, purchase_id, received_on, data, deleted, updated_at)
  values (p_id, coalesce(p_supplier, ''), coalesce(p_purchase, ''), nullif(p_received, '')::date, coalesce(p_data, '{}'::jsonb), coalesce(p_deleted, false), now())
  on conflict (id) do update set supplier_id = excluded.supplier_id, purchase_id = excluded.purchase_id,
    received_on = excluded.received_on, data = excluded.data, deleted = excluded.deleted, updated_at = now();
end $$;

create or replace function public.owner_list_transport(p_code text)
returns table (id text, supplier_id text, purchase_id text, received_on text, data jsonb, deleted boolean)
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select t.id, t.supplier_id, t.purchase_id, to_char(t.received_on, 'YYYY-MM-DD'), t.data, t.deleted
    from purchase_transport t order by t.received_on desc nulls last;
end $$;

revoke all on function public.owner_save_transport(text, text, text, text, text, jsonb, boolean) from public;
revoke all on function public.owner_list_transport(text) from public;
grant execute on function public.owner_save_transport(text, text, text, text, text, jsonb, boolean) to anon, authenticated;
grant execute on function public.owner_list_transport(text) to anon, authenticated;

select 'brands fixed, transport ready' as result;
