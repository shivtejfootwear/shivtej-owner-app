-- Owner update 46: stock problems are written to the stock log instead of being ignored
-- Run once in Supabase SQL Editor. Safe to run again.

-- STEP 1: _apply_delta: if a sale or return would take qty below 0, the shortfall is written to the stock log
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
begin
  if exists (select 1 from stock_log where op_id = p_op) then
    return (select qty_after from stock_log where op_id = p_op);
  end if;

  select * into prod from products where id = p_product for update;
  if not found then raise exception 'PRODUCT_NOT_FOUND %', p_product; end if;

  for c in select value from jsonb_array_elements(coalesce(prod.colours, '[]'::jsonb)) loop
    if lower(coalesce(c->>'name', c->>'colour')) = lower(p_colour) then
      newsizes := '[]'::jsonb;
      for s in select value from jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) loop
        if (s->>'size') = p_size then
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

-- STEP 2: owner_create_bill: a bill is still saved, but a line whose stock could not be taken
-- is written to the stock log (it was only sent back as a warning before, and the phone ignores it)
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
    exception when others then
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

-- STEP 3: check (after the next sale or stock change). Lines with STOCK_SHORT or SALE_NOT_DEDUCTED are problems.
select op_id, product_id, colour, size, delta, qty_after, reason, created_at
from public.stock_log
where reason like 'STOCK_SHORT%' or reason like 'SALE_NOT_DEDUCTED%'
order by id desc limit 20;
