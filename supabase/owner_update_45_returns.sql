-- Shivtej Footwear - update 45: returns and exchanges, and the Recycle Bin (update 44) once more.
-- Safe to run again: nothing is deleted, no stock and no bill is changed.
-- PART 1 is the same as update 44, so it does not matter whether that one was run before.
-- PART 2: a piece the customer got in an exchange can be returned or exchanged again
--         (before, the server refused it: RETURN_TOO_MANY).
-- PART 3: the Managers app knows that a piece given out in an exchange is sold.

-- PART 1 ------------------------------------------------------------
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

-- PART 2 ------------------------------------------------------------
create or replace function public.owner_process_return(p_code text, p jsonb) returns jsonb
language plpgsql security definer set search_path = public as $$
declare
  rid text := p->>'id';
  k text := upper(coalesce(p->>'kind', 'RETURN'));
  rtype text := upper(coalesce(p->>'ref_type', 'ORDER'));
  refid text := p->>'ref_id';
  v_restock boolean := coalesce((p->>'restock')::boolean, true);
  o orders%rowtype; b pos_bills%rowtype;
  sold_items jsonb;
  rec record; q int; sold int; done int; have int;
  total_sold int; total_ret int;
  warns jsonb := '[]'::jsonb;
begin
  perform _owner_ok(p_code);
  if rid is null or rid = '' or refid is null or k not in ('RETURN', 'EXCHANGE') or rtype not in ('ORDER', 'BILL') then
    raise exception 'INVALID_RETURN';
  end if;
  if jsonb_typeof(p->'items_in') is distinct from 'array' or jsonb_array_length(p->'items_in') = 0 then
    raise exception 'INVALID_RETURN: no items selected';
  end if;
  if k = 'EXCHANGE' and (jsonb_typeof(p->'items_out') is distinct from 'array' or jsonb_array_length(p->'items_out') = 0) then
    raise exception 'INVALID_RETURN: an exchange needs replacement items';
  end if;

  -- lock the sale first: concurrent / repeated requests for the same sale are processed one after another
  if rtype = 'ORDER' then
    select * into o from orders where id = refid for update;
    if not found then raise exception 'ORDER_NOT_FOUND %', refid; end if;
    sold_items := coalesce(o.items, '[]'::jsonb);
  else
    select * into b from pos_bills where id = refid for update;
    if not found then raise exception 'BILL_NOT_FOUND %', refid; end if;
    sold_items := coalesce(b.items, '[]'::jsonb);
  end if;

  if exists (select 1 from returns_log where id = rid) then
    return jsonb_build_object('ok', true, 'duplicate', true);
  end if;
  if rtype = 'ORDER' and (not coalesce(o.stock_deducted, false) or o.order_status = 'Cancelled') then
    raise exception 'ORDER_NOT_RETURNABLE';
  end if;

  -- 1) items coming back: never more than was sold and not yet returned
  for rec in select value as it, ordinality as idx from jsonb_array_elements(p->'items_in') with ordinality loop
    q := (rec.it->>'qty')::int;
    if q is null or q < 1 then raise exception 'INVALID_RETURN: quantity'; end if;
    select coalesce(sum(coalesce((x->>'qty')::int, (x->>'q')::int, 1)), 0) into sold
      from jsonb_array_elements(sold_items) x
     where coalesce(x->>'productId', x->>'id') = rec.it->>'productId'
       and lower(coalesce(x->>'colour', '')) = lower(coalesce(rec.it->>'colour', ''))
       and coalesce(x->>'size', '') = coalesce(rec.it->>'size', '');
    -- a piece given out in an exchange on this same bill is with the customer too, so it can come back as well
    select sold + coalesce(sum((z->>'qty')::int), 0) into sold
      from returns_log r, jsonb_array_elements(coalesce(r.items_out, '[]'::jsonb)) z
     where r.ref_type = rtype and r.ref_id = refid
       and z->>'productId' = rec.it->>'productId'
       and lower(coalesce(z->>'colour', '')) = lower(coalesce(rec.it->>'colour', ''))
       and coalesce(z->>'size', '') = coalesce(rec.it->>'size', '');
    select coalesce(sum((y->>'qty')::int), 0) into done
      from returns_log r, jsonb_array_elements(coalesce(r.items_in, '[]'::jsonb)) y
     where r.ref_type = rtype and r.ref_id = refid
       and y->>'productId' = rec.it->>'productId'
       and lower(coalesce(y->>'colour', '')) = lower(coalesce(rec.it->>'colour', ''))
       and coalesce(y->>'size', '') = coalesce(rec.it->>'size', '');
    if q > sold - done then
      raise exception 'RETURN_TOO_MANY: only % can still be returned for % (% / %)',
        greatest(sold - done, 0), coalesce(rec.it->>'name', ''), rec.it->>'colour', rec.it->>'size';
    end if;
    if v_restock then
      begin
        perform _apply_delta(rec.it->>'productId', rec.it->>'colour', rec.it->>'size', q,
                             'RET:' || rid || ':in:' || rec.idx,
                             case when k = 'EXCHANGE' then 'EXCHANGE_IN' else 'RETURN' end, refid);
      exception when others then
        warns := warns || jsonb_build_array(sqlerrm);
      end;
    end if;
  end loop;

  -- 2) exchange: replacement items must really be in stock, otherwise the whole thing is rolled back
  if k = 'EXCHANGE' then
    for rec in select value as it, ordinality as idx from jsonb_array_elements(p->'items_out') with ordinality loop
      q := (rec.it->>'qty')::int;
      if q is null or q < 1 then raise exception 'INVALID_RETURN: quantity'; end if;
      perform 1 from products where id = rec.it->>'productId' for update;
      have := _variant_qty(rec.it->>'productId', rec.it->>'colour', rec.it->>'size');
      if have is null or have < q then
        raise exception 'STOCK: only % left of % (% / %)', coalesce(have, 0), coalesce(rec.it->>'name', ''), rec.it->>'colour', rec.it->>'size';
      end if;
      perform _apply_delta(rec.it->>'productId', rec.it->>'colour', rec.it->>'size', -q,
                           'RET:' || rid || ':out:' || rec.idx, 'EXCHANGE_OUT', refid);
    end loop;
  end if;

  insert into returns_log (id, kind, ref_type, ref_id, reason, refund, restock, items_in, items_out, note, created_at)
  values (rid, k, rtype, refid, left(coalesce(p->>'reason', ''), 300),
          coalesce((p->>'refund')::numeric, 0), v_restock, p->'items_in', p->'items_out',
          left(coalesce(p->>'note', ''), 300), coalesce((p->>'created_at')::timestamptz, now()));

  if rtype = 'ORDER' then
    select coalesce(sum(coalesce((x->>'qty')::int, (x->>'q')::int, 1)), 0) into total_sold
      from jsonb_array_elements(sold_items) x;
    select coalesce(sum((y->>'qty')::int), 0) into total_ret
      from returns_log r, jsonb_array_elements(coalesce(r.items_in, '[]'::jsonb)) y
     where r.ref_type = 'ORDER' and r.ref_id = refid and r.kind = 'RETURN';
    update orders set updated_at = now(),
           order_status = case when k = 'EXCHANGE' then 'Exchanged'
                               when total_ret >= total_sold then 'Returned'
                               else order_status end
     where id = refid;
  end if;

  return jsonb_build_object('ok', true, 'warnings', warns);
end $$;

-- PART 3 ------------------------------------------------------------
create or replace function public._barcode_sold_bill(p_code text) returns text
language sql stable security definer set search_path = public as $$
  select t.bill_no from (
    select b.bill_no::text as bill_no, b.created_at as at
      from pos_bills b,
           jsonb_array_elements(case when jsonb_typeof(b.items) = 'array' then b.items else '[]'::jsonb end) it
     where not coalesce(b.deleted, false)
       and trim(p_code) = any (string_to_array(replace(coalesce(it->>'barcode', ''), ' ', ''), ','))
       and not exists (
         select 1
           from returns_log r,
                jsonb_array_elements(case when jsonb_typeof(r.items_in) = 'array' then r.items_in else '[]'::jsonb end) y
          where coalesce(r.restock, false)
            and r.created_at >= b.created_at
            and ( y->>'barcode' = trim(p_code)
               -- older returns have no barcode: the same item of the same bill came back
               or ( coalesce(y->>'barcode', '') = '' and r.ref_id = b.id::text
                    and y->>'productId' = it->>'productId' and y->>'colour' = it->>'colour' and y->>'size' = it->>'size') ))
    union all
    -- a piece given out in an exchange is sold on that bill too, until it comes back
    select b.bill_no::text, x.created_at
      from returns_log x
      join pos_bills b on b.id::text = x.ref_id,
           jsonb_array_elements(case when jsonb_typeof(x.items_out) = 'array' then x.items_out else '[]'::jsonb end) z
     where x.ref_type = 'BILL' and not coalesce(b.deleted, false)
       and trim(p_code) = any (string_to_array(replace(coalesce(z->>'barcode', ''), ' ', ''), ','))
       and not exists (
         select 1
           from returns_log r,
                jsonb_array_elements(case when jsonb_typeof(r.items_in) = 'array' then r.items_in else '[]'::jsonb end) y
          where coalesce(r.restock, false) and r.id <> x.id
            and r.created_at >= x.created_at and y->>'barcode' = trim(p_code))
  ) t
   where trim(coalesce(p_code, '')) <> ''
     -- an old shared barcode (one code for every piece of a size) is never "sold" while that size still has stock
     and not exists (
       select 1
         from products p,
              jsonb_array_elements(case when jsonb_typeof(to_jsonb(p.colours)) = 'array' then to_jsonb(p.colours) else '[]'::jsonb end) cc,
              jsonb_array_elements(case when jsonb_typeof(cc->'sizes') = 'array' then cc->'sizes' else '[]'::jsonb end) ss
        where ( (ss->>'barcode') = trim(p_code)
             or (jsonb_typeof(ss->'barcodes') = 'array' and ss->'barcodes' ? trim(p_code)) )
          and jsonb_array_length(case when jsonb_typeof(ss->'barcodes') = 'array' then ss->'barcodes' else '[]'::jsonb end) <= 1
          and coalesce(nullif(ss->>'qty', '')::numeric, 0) > 0)
   order by t.at desc
   limit 1
$$;

select case when to_regprocedure('public.owner_bin_put(text,text,text,text,text)') is not null
             and pg_get_functiondef('public.owner_process_return(text,jsonb)'::regprocedure) like '%items_out%jsonb_array_elements(coalesce(r.items_out%'
            then 'OK: update 45 is installed'
            else 'PROBLEM: update 45 did not install - send a screenshot' end as result;
