-- Shivtej Footwear - update 42: puts back the bills that went wrong on 21 Dec 2026.
--
-- What happened: bill B261221-0167 (3:24 PM, ALEXA 16 ONION 7 + ALEXA 14 PEACH 7, Rs 900) was left open in "Edit bill".
-- At 7:21 PM the SWISS-11 sale was made on the same screen, so it REPLACED bill 0167 instead of making a new bill.
-- This script:
--   1) makes the SWISS-11 sale its own new bill, at its own time (7:21 PM), with the same money;
--   2) puts bill 0167 back exactly as it was (same number, same 3:24 PM time, same items and rates, Rs 900);
--   3) takes ALEXA 16 ONION 7 and ALEXA 14 PEACH 7 out of stock again (the edit had put them back);
--   4) any bill that was restored on the phone but is still "deleted" on the server is shown again.
-- Safe to run twice: when bill 0167 already has ALEXA 14, steps 1-3 do nothing.

do $$
declare
  b pos_bills%rowtype; a16 text; a14 text; net16 int; net14 int;
  newid text; nextno int; no_txt text; edit_at timestamptz;
begin
  select * into b from pos_bills where bill_no = 'B261221-0167' order by created_at limit 1;
  if not found then raise notice 'Bill B261221-0167 not found - nothing changed'; return; end if;
  if b.items::text ilike '%ALEXA 14%' then raise notice 'Bill 0167 already has ALEXA 14 - nothing changed'; return; end if;

  select id into a16 from products where upper(trim(article)) = 'ALEXA 16' order by updated_at desc nulls last limit 1;
  select id into a14 from products where upper(trim(article)) = 'ALEXA 14' order by updated_at desc nulls last limit 1;
  if a16 is null or a14 is null then raise exception 'ALEXA 16 or ALEXA 14 is not in products - nothing changed'; end if;

  -- 1) the 7:21 PM sale (what bill 0167 holds now) becomes its own bill
  select min(created_at) into edit_at from stock_log where op_id like b.id || '#ev%';
  select coalesce(max((regexp_match(bill_no, '-(\d+)$'))[1]::int), 0) + 1 into nextno from pos_bills;
  newid := gen_random_uuid()::text;
  no_txt := 'B' || to_char(coalesce(edit_at, now()) at time zone 'Asia/Kolkata', 'YYMMDD') || '-' || lpad(nextno::text, 4, '0');
  insert into pos_bills (id, bill_no, total, payment_method, items, created_at,
                         sales_person_id, sales_person, customer_name, customer_mobile, customer_address,
                         total_mrp, total_discount, sub_total, tax_percent, tax_amount, amount_paid, balance, meta)
  values (newid, no_txt, b.total, b.payment_method, b.items, coalesce(edit_at, now()),
          b.sales_person_id, b.sales_person, b.customer_name, b.customer_mobile, b.customer_address,
          b.total_mrp, b.total_discount, b.sub_total, b.tax_percent, b.tax_amount, b.amount_paid, b.balance, b.meta);

  -- 2) bill 0167 exactly as it was at 3:24 PM
  update pos_bills set
      items = jsonb_build_array(
        jsonb_build_object('productId', a16, 'article', 'ALEXA 16', 'name', 'BINNY ALEXA 16', 'colour', 'ONION', 'size', '7',
                           'barcode', '', 'qty', 1, 'price', 450, 'mrp', 549),
        jsonb_build_object('productId', a14, 'article', 'ALEXA 14', 'name', 'BINNY ALEXA 14', 'colour', 'PEACH', 'size', '7',
                           'barcode', '2990000078254', 'qty', 1, 'price', 450, 'mrp', 549)),
      total = 900, total_mrp = 1098, total_discount = 198, sub_total = 900, tax_amount = 0,
      amount_paid = 900, balance = 0, payment_method = 'Cash'
   where id = b.id;

  -- 3) stock: both pairs went out with bill 0167 (only the missing part is taken, never twice)
  select coalesce(sum(delta), 0) into net16 from stock_log where op_id like b.id || '#%' and product_id = a16;
  select coalesce(sum(delta), 0) into net14 from stock_log where op_id like b.id || '#%' and product_id = a14;
  if net16 > -1 then perform _apply_delta(a16, 'ONION', '7', -1 - net16, b.id || '#fix42a', 'BILL_REPAIR', b.bill_no); end if;
  if net14 > -1 then perform _apply_delta(a14, 'PEACH', '7', -1 - net14, b.id || '#fix42b', 'BILL_REPAIR', b.bill_no); end if;

  raise notice 'Done: 0167 back to Rs 900, SWISS-11 sale is now bill %', no_txt;
end $$;

-- 4) a bill restored on the phone after it was deleted is shown again on the server too
update pos_bills p set deleted = false, deleted_at = null
 where p.deleted
   and exists (select 1 from stock_log s where s.op_id like p.id || '#res%'
                and s.created_at > coalesce(p.deleted_at, 'epoch'::timestamptz));

-- what the bills of 21 Dec look like now (send a screenshot of this)
select bill_no,
       to_char(created_at at time zone 'Asia/Kolkata', 'HH12:MI AM') as time,
       (select string_agg((i->>'article') || ' ' || (i->>'colour') || ' ' || (i->>'size'), ' + ')
          from jsonb_array_elements(items) i) as items,
       total, case when deleted then 'DELETED' else 'ok' end as status
  from pos_bills
 where created_at >= '2026-12-21 00:00+05:30' and created_at < '2026-12-22 00:00+05:30'
 order by created_at;
