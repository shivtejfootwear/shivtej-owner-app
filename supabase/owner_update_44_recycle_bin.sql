-- Shivtej Footwear - update 44: Recycle Bin.
-- Deleting staff, a customer, a supplier, a customer payment or an item puts it in the Recycle Bin.
-- Nothing is lost: staff / customers / suppliers stay in their tables (only hidden in the app),
-- a payment is only marked deleted, and an item is saved here in full before it is taken off the website.
-- Restore puts it back exactly as it was.

create table if not exists public.owner_recycle (
  id          bigserial primary key,
  kind        text not null,              -- STAFF, CUSTOMER, SUPPLIER, PAYMENT, PRODUCT
  ref_id      text not null,
  label       text not null default '',
  detail      text not null default '',
  data        jsonb,                      -- PRODUCT: the whole product row as it was
  deleted_at  timestamptz not null default now(),
  restored_at timestamptz
);
create index if not exists owner_recycle_ref on public.owner_recycle (kind, ref_id);
alter table public.owner_recycle enable row level security;   -- only the owner functions below use it

-- Put one thing in the Recycle Bin. Safe to send twice.
create or replace function public.owner_bin_put(p_code text, p_kind text, p_ref text, p_label text, p_detail text) returns jsonb
language plpgsql security definer set search_path = public as $$
declare snap jsonb;
begin
  perform _owner_ok(p_code);
  if p_kind not in ('STAFF', 'CUSTOMER', 'SUPPLIER', 'PAYMENT', 'PRODUCT') then raise exception 'BAD_KIND'; end if;
  if exists (select 1 from owner_recycle where kind = p_kind and ref_id = p_ref and restored_at is null) then
    return jsonb_build_object('ok', true, 'duplicate', true);
  end if;
  if p_kind = 'PRODUCT' then
    select to_jsonb(p) into snap from products p where p.id = p_ref;
    insert into owner_recycle (kind, ref_id, label, detail, data) values (p_kind, p_ref, coalesce(p_label, ''), coalesce(p_detail, ''), snap);
    delete from products where id = p_ref;
  elsif p_kind = 'PAYMENT' then
    update owner_customer_payments set deleted = true where id = p_ref;
    insert into owner_recycle (kind, ref_id, label, detail) values (p_kind, p_ref, coalesce(p_label, ''), coalesce(p_detail, ''));
  else
    insert into owner_recycle (kind, ref_id, label, detail) values (p_kind, p_ref, coalesce(p_label, ''), coalesce(p_detail, ''));
  end if;
  return jsonb_build_object('ok', true);
end $$;

-- Take one thing back out of the Recycle Bin, as it was. Safe to send twice.
create or replace function public.owner_bin_restore(p_code text, p_kind text, p_ref text) returns jsonb
language plpgsql security definer set search_path = public as $$
declare snap jsonb;
begin
  perform _owner_ok(p_code);
  if p_kind = 'PRODUCT' then
    select data into snap from owner_recycle
      where kind = 'PRODUCT' and ref_id = p_ref and restored_at is null and data is not null
      order by deleted_at desc limit 1;
    if snap is not null and not exists (select 1 from products where id = p_ref) then
      insert into products select (jsonb_populate_record(null::public.products, snap)).*;
    end if;
  elsif p_kind = 'PAYMENT' then
    update owner_customer_payments set deleted = false where id = p_ref;
  end if;
  update owner_recycle set restored_at = now() where kind = p_kind and ref_id = p_ref and restored_at is null;
  return jsonb_build_object('ok', true);
end $$;

-- Everything in the Recycle Bin now (newest first), without the saved item data.
create or replace function public.owner_bin_list(p_code text) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return coalesce((select jsonb_agg(jsonb_build_object('kind', kind, 'ref_id', ref_id, 'label', label,
      'detail', detail, 'deleted_at', deleted_at) order by deleted_at desc)
    from owner_recycle where restored_at is null), '[]'::jsonb);
end $$;

grant execute on function public.owner_bin_put(text, text, text, text, text) to anon, authenticated;
grant execute on function public.owner_bin_restore(text, text, text) to anon, authenticated;
grant execute on function public.owner_bin_list(text) to anon, authenticated;

select 'OK: update 44 is installed' as result;
