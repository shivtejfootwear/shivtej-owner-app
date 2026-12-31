-- OWNER UPDATE (sale barcodes): a sale takes its barcodes off the product in the SAME server step that takes its quantity.
--
-- Why the old way failed: a sale sent two separate things to the server, the quantity (owner_create_bill -> _apply_delta)
-- and the product with its barcode list (BARCODE_ASSIGNMENT). When the quantity could not be taken (a size or colour
-- name that did not match exactly), the sale was still saved and the barcode was still removed, so the quantity stayed
-- while the barcode went. Now:
--   1) a sold line removes its barcodes only when its quantity was taken, in the same transaction;
--   2) a line whose quantity cannot be taken keeps its barcodes and is written to stock_log (SALE_NOT_DEDUCTED);
--   3) colour and size names match ignoring upper/lower case and extra spaces; only the first matching size changes.
-- Safe to run again.
--
-- STEP 1 of 2 (run this whole file once in Supabase SQL Editor). Then the last line says OK or PROBLEM.

create or replace function public._apply_delta(
  p_product text, p_colour text, p_size text, p_delta int,
  p_op text, p_reason text, p_ref text) returns int
language plpgsql security definer set search_path = public as $$
declare
  prod products%rowtype;
  c jsonb; s jsonb;
  newcols jsonb := '[]'::jsonb;
  newsizes jsonb;
  newq int := null;
  rawq int := null;
  hit boolean := false;
begin
  if exists (select 1 from stock_log where op_id = p_op) then
    return (select qty_after from stock_log where op_id = p_op);
  end if;

  select * into prod from products where id = p_product for update;
  if not found then raise exception 'PRODUCT_NOT_FOUND %', p_product; end if;

  for c in select value from jsonb_array_elements(coalesce(prod.colours, '[]'::jsonb)) loop
    if lower(btrim(coalesce(c->>'name', c->>'colour'))) = lower(btrim(p_colour)) then
      newsizes := '[]'::jsonb;
      for s in select value from jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) loop
        if not hit and upper(btrim(s->>'size')) = upper(btrim(p_size)) then
          hit := true;
          rawq := coalesce((s->>'qty')::int, 0) + p_delta;
          newq := greatest(0, rawq);
          s := jsonb_set(s, '{qty}', to_jsonb(newq));
        end if;
        newsizes := newsizes || jsonb_build_array(s);
      end loop;
      c := jsonb_set(c, '{sizes}', newsizes);
    end if;
    newcols := newcols || jsonb_build_array(c);
  end loop;

  if newq is null then
    raise exception 'VARIANT_NOT_FOUND % / % / %', p_product, p_colour, p_size;
  end if;

  update products set colours = newcols, updated_at = now() where id = p_product;
  insert into stock_log (op_id, product_id, article, colour, size, delta, qty_after, reason, ref)
  values (p_op, p_product, prod.article, p_colour, p_size, p_delta, newq, p_reason, p_ref);

  -- the server had less than the change needed: qty is kept at 0, and this is written down
  if rawq < 0 then
    insert into stock_log (op_id, product_id, article, colour, size, delta, qty_after, reason, ref)
    values (p_op || '#short', p_product, prod.article, p_colour, p_size, 0, newq,
            'STOCK_SHORT: ' || p_reason || ' wanted ' || p_delta || ', server had ' || (rawq - p_delta), p_ref);
  end if;
  return newq;
end $$;

-- takes the given barcodes off one size (the single barcode field and the barcode list).
-- Returns how many barcodes were taken off. Called only after that size's quantity was taken.
create or replace function public._barcodes_out(p_product text, p_colour text, p_size text, p_codes text)
returns int
language plpgsql security definer set search_path = public as $$
declare
  prod products%rowtype;
  want text[];
  cur text[];
  keep text[];
  c jsonb; s jsonb;
  newcols jsonb := '[]'::jsonb;
  newsizes jsonb;
  hit boolean := false;
  gone int := 0;
begin
  want := array(select btrim(u.x) from unnest(string_to_array(coalesce(p_codes, ''), ',')) as u(x) where btrim(u.x) <> '');
  if coalesce(array_length(want, 1), 0) = 0 then return 0; end if;

  select * into prod from products where id = p_product for update;
  if not found then return 0; end if;

  for c in select value from jsonb_array_elements(coalesce(prod.colours, '[]'::jsonb)) loop
    if lower(btrim(coalesce(c->>'name', c->>'colour'))) = lower(btrim(p_colour)) then
      newsizes := '[]'::jsonb;
      for s in select value from jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) loop
        if not hit and upper(btrim(s->>'size')) = upper(btrim(p_size)) then
          hit := true;
          -- every code this size holds now: the single barcode field and the barcode list
          cur := array(
            select distinct t.x from (
              select btrim(u.x) as x from unnest(string_to_array(coalesce(s->>'barcode', ''), ',')) as u(x)
              union all
              select btrim(v.e) from jsonb_array_elements_text(
                       case when jsonb_typeof(s->'barcodes') = 'array' then s->'barcodes' else '[]'::jsonb end) as v(e)
            ) t
            where t.x <> ''
          );
          keep := array(select k.x from unnest(cur) as k(x) where not (k.x = any(want)));
          gone := coalesce(array_length(cur, 1), 0) - coalesce(array_length(keep, 1), 0);
          -- the single barcode field keeps the first code left (the same form the phone sends)
          s := jsonb_set(s, '{barcode}', to_jsonb(coalesce(keep[1], '')));
          s := jsonb_set(s, '{barcodes}', to_jsonb(coalesce(keep, '{}'::text[])));
        end if;
        newsizes := newsizes || jsonb_build_array(s);
      end loop;
      c := jsonb_set(c, '{sizes}', newsizes);
    end if;
    newcols := newcols || jsonb_build_array(c);
  end loop;

  if gone > 0 then
    update products set colours = newcols, updated_at = now() where id = p_product;
  end if;
  return gone;
end $$;

-- owner_create_bill: same as before, plus the sold barcodes leave the product in the same step as the quantity.
create or replace function public.owner_create_bill(p_code text, p jsonb) returns jsonb
language plpgsql security definer set search_path = public as $$
declare rec record; warns jsonb := '[]'::jsonb; bid text := p->>'id';
begin
  perform _owner_ok(p_code);
  insert into pos_bills (id, bill_no, total, payment_method, items, created_at,
                         sales_person_id, sales_person, customer_name, customer_mobile, customer_address,
                         total_mrp, total_discount, sub_total, tax_percent, tax_amount, amount_paid, balance, meta)
  values (bid, p->>'bill_no', (p->>'total')::numeric, p->>'payment_method', p->'items',
          coalesce((p->>'created_at')::timestamptz, now()),
          nullif(p->>'sales_person_id',''), nullif(p->>'sales_person',''),
          nullif(p->>'customer_name',''), nullif(p->>'customer_mobile',''), nullif(p->>'customer_address',''),
          (p->>'total_mrp')::numeric, (p->>'total_discount')::numeric, (p->>'sub_total')::numeric,
          (p->>'tax_percent')::numeric, (p->>'tax_amount')::numeric,
          (p->>'amount_paid')::numeric, (p->>'balance')::numeric, p->'meta')
  on conflict (id) do nothing;
  if not found then
    return jsonb_build_object('ok', true, 'duplicate', true);
  end if;
  for rec in select value as it, ordinality as idx
               from jsonb_array_elements(coalesce(p->'items','[]'::jsonb)) with ordinality loop
    begin
      perform _apply_delta(rec.it->>'productId', rec.it->>'colour', rec.it->>'size',
                           -((rec.it->>'qty')::int), bid || '#' || rec.idx, 'POS_SALE', p->>'bill_no');
      -- the quantity was taken: now the sold pieces' barcodes leave the same size (same step, same transaction)
      perform _barcodes_out(rec.it->>'productId', rec.it->>'colour', rec.it->>'size', rec.it->>'barcode');
    exception when others then
      -- nothing of this line is changed (quantity and barcodes stay together); the line is written down
      warns := warns || jsonb_build_array(sqlerrm);
      insert into stock_log (op_id, product_id, article, colour, size, delta, qty_after, reason, ref)
      values (bid || '#' || rec.idx || '#notdeducted', rec.it->>'productId',
              coalesce((select article from products where id = rec.it->>'productId'), ''),
              rec.it->>'colour', rec.it->>'size', 0, 0,
              'SALE_NOT_DEDUCTED: ' || sqlerrm || ' (qty ' || coalesce(rec.it->>'qty', '?') || ')', p->>'bill_no')
      on conflict (op_id) do nothing;
    end;
  end loop;
  return jsonb_build_object('ok', true, 'warnings', warns);
end $$;

grant execute on function public.owner_create_bill(text, jsonb) to anon, authenticated;

-- STEP 2 of 2 (check): the last line says OK or PROBLEM.
select case
         when to_regprocedure('public._barcodes_out(text,text,text,text)') is not null
          and to_regprocedure('public.owner_create_bill(text,jsonb)') is not null
         then 'OK: sale barcodes update is installed (quantity and barcodes leave together on a sale).'
         else 'PROBLEM: sale barcodes update is incomplete - send a screenshot of the error above.'
       end as status;
