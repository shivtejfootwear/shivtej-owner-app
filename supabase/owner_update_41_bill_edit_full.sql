-- Shivtej Footwear - update 41: editing a POS bill now saves EVERYTHING on the server.
-- Before: an edit saved only the items, total and payment method. Customer, sales person, MRP / discount,
-- paid amount and balance stayed old on the server, and the next sync put the OLD values back on the phone.
-- Stock moves exactly as before (same op ids), so running this twice changes nothing.

create or replace function public.owner_update_bill(p_code text, p jsonb) returns jsonb
language plpgsql security definer set search_path = public as $$
declare rec record; warns jsonb := '[]'::jsonb; bid text := p->>'id'; cyc text := coalesce(p->>'cycle','0');
        existing pos_bills%rowtype;
begin
  perform _owner_ok(p_code);
  -- this exact edit (cycle) already ran? do nothing (a re-sync must not move stock again)
  if exists (select 1 from stock_log where op_id like bid || '#ev' || cyc || '#%') then
    return jsonb_build_object('ok', true, 'duplicate', true);
  end if;
  select * into existing from pos_bills where id = bid for update;

  if found then
    -- put the OLD items back into stock (unique op id per edit, so a re-sync does nothing)
    for rec in select value as it, ordinality as idx
                 from jsonb_array_elements(coalesce(existing.items,'[]'::jsonb)) with ordinality loop
      begin
        perform _apply_delta(rec.it->>'productId', rec.it->>'colour', rec.it->>'size',
                             ((rec.it->>'qty')::int), bid || '#eu' || cyc || '#' || rec.idx, 'BILL_EDIT_UNDO', existing.bill_no);
      exception when others then warns := warns || jsonb_build_array('undo: ' || sqlerrm); end;
    end loop;
    update pos_bills set
        items = p->'items',
        total = (p->>'total')::numeric,
        payment_method = p->>'payment_method',
        sales_person_id  = case when p ? 'sales_person_id'  then p->>'sales_person_id'  else sales_person_id end,
        sales_person     = case when p ? 'sales_person'     then p->>'sales_person'     else sales_person end,
        customer_name    = case when p ? 'customer_name'    then p->>'customer_name'    else customer_name end,
        customer_mobile  = case when p ? 'customer_mobile'  then p->>'customer_mobile'  else customer_mobile end,
        customer_address = case when p ? 'customer_address' then p->>'customer_address' else customer_address end,
        total_mrp      = case when p ? 'total_mrp'      then (p->>'total_mrp')::numeric      else total_mrp end,
        total_discount = case when p ? 'total_discount' then (p->>'total_discount')::numeric else total_discount end,
        sub_total      = case when p ? 'sub_total'      then (p->>'sub_total')::numeric      else sub_total end,
        tax_percent    = case when p ? 'tax_percent'    then (p->>'tax_percent')::numeric    else tax_percent end,
        tax_amount     = case when p ? 'tax_amount'     then (p->>'tax_amount')::numeric     else tax_amount end,
        amount_paid    = case when p ? 'amount_paid'    then (p->>'amount_paid')::numeric    else amount_paid end,
        balance        = case when p ? 'balance'        then (p->>'balance')::numeric        else balance end
     where id = bid;
  else
    -- the create never reached the server: insert the whole bill now
    insert into pos_bills (id, bill_no, total, payment_method, items, created_at,
                           sales_person_id, sales_person, customer_name, customer_mobile, customer_address,
                           total_mrp, total_discount, sub_total, tax_percent, tax_amount, amount_paid, balance, meta)
    values (bid, p->>'bill_no', (p->>'total')::numeric, p->>'payment_method',
            p->'items', coalesce((p->>'created_at')::timestamptz, now()),
            p->>'sales_person_id', p->>'sales_person', p->>'customer_name', p->>'customer_mobile', p->>'customer_address',
            (p->>'total_mrp')::numeric, (p->>'total_discount')::numeric, (p->>'sub_total')::numeric,
            (p->>'tax_percent')::numeric, (p->>'tax_amount')::numeric, (p->>'amount_paid')::numeric,
            (p->>'balance')::numeric, p->'meta');
  end if;

  -- take the NEW items out of stock
  for rec in select value as it, ordinality as idx
               from jsonb_array_elements(coalesce(p->'items','[]'::jsonb)) with ordinality loop
    begin
      perform _apply_delta(rec.it->>'productId', rec.it->>'colour', rec.it->>'size',
                           -((rec.it->>'qty')::int), bid || '#ev' || cyc || '#' || rec.idx, 'POS_SALE', p->>'bill_no');
    exception when others then warns := warns || jsonb_build_array('apply: ' || sqlerrm); end;
  end loop;
  return jsonb_build_object('ok', true, 'warnings', warns);
end $$;

grant execute on function public.owner_update_bill(text, jsonb) to anon, authenticated;

select case when to_regprocedure('public.owner_update_bill(text,jsonb)') is not null
            then 'OK: update 41 is installed (bill edit saves customer, sales person, paid and balance).'
            else 'PROBLEM: update 41 did not install - send a screenshot.' end as status;
