-- Shivtej Footwear - update 46: the empty box of a sold pair can be used again for another pair.
-- Safe to run again: nothing is deleted, no stock and no bill is changed.
-- PART 1: when its box is used again, the barcode leaves the old item (before, the server refused it: BARCODE_DUPLICATE).
-- PART 2: the Managers app does not call such a barcode "sold" any more.
-- PART 3: the Managers app finds a sold piece by its barcode even when its item was changed after the sale.

-- PART 1 ------------------------------------------------------------
-- Takes one barcode off every other item. The stock, photos and prices of that item stay as they are.
create or replace function public._barcode_off(p_code text, p_keep text) returns void
language plpgsql security definer set search_path = public set jit = off as $$
declare pr record;
begin
  if trim(coalesce(p_code, '')) = '' then return; end if;
  for pr in select p.id, p.colours from products p
             where p.id <> p_keep and jsonb_typeof(p.colours) = 'array' and position(p_code in p.colours::text) > 0
             for update loop
    update products set updated_at = now(), colours = (
      select coalesce(jsonb_agg(
               case when jsonb_typeof(c->'sizes') = 'array' then jsonb_set(c, '{sizes}', (
                 select coalesce(jsonb_agg(
                          case when s->>'barcode' = p_code or (jsonb_typeof(s->'barcodes') = 'array' and s->'barcodes' ? p_code)
                               then s || jsonb_build_object(
                                      'barcodes', case when jsonb_typeof(s->'barcodes') = 'array' then (s->'barcodes') - p_code else '[]'::jsonb end,
                                      'barcode', case when s->>'barcode' is distinct from p_code then coalesce(s->>'barcode', '')
                                                      when jsonb_typeof(s->'barcodes') = 'array' then coalesce(((s->'barcodes') - p_code)->>0, '')
                                                      else '' end)
                               else s end order by si), '[]'::jsonb)
                   from jsonb_array_elements(c->'sizes') with ordinality x(s, si)))
                    else c end order by ci), '[]'::jsonb)
        from jsonb_array_elements(pr.colours) with ordinality y(c, ci))
     where id = pr.id;
  end loop;
end $$;
revoke all on function public._barcode_off(text, text) from public, anon, authenticated;

create or replace function public.owner_upsert_product(p_code text, p jsonb) returns text
language plpgsql security definer set search_path = public set jit = off as $$
declare
  ex jsonb; outc jsonb := '[]'::jsonb; c jsonb; s jsonb; ns jsonb;
  exq text; allsizes jsonb; bc text; pid text := p->>'id';
begin
  perform _owner_ok(p_code);
  select colours into ex from products where id = pid for update;

  for c in select value from jsonb_array_elements(coalesce(p->'colours', '[]'::jsonb)) loop
    ns := '[]'::jsonb;
    for s in select value from jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) loop
      bc := nullif(s->>'barcode', '');
      -- boxes used again: the phone says their old sale is over, so these barcodes leave the old item first
      if jsonb_typeof(s->'old_bills') = 'object' then
        perform _barcode_off(k, pid) from jsonb_object_keys(s->'old_bills') k;
      end if;
      if bc is not null and exists (
           select 1 from products pr,
                  jsonb_array_elements(coalesce(pr.colours,'[]'::jsonb)) pc,
                  jsonb_array_elements(coalesce(pc->'sizes','[]'::jsonb)) ps
           where pr.id <> pid and ps->>'barcode' = bc) then
        raise exception 'BARCODE_DUPLICATE %', bc;
      end if;
      if ex is not null then
        exq := null;
        select e2->>'qty' into exq
          from jsonb_array_elements(ex) e1,
               jsonb_array_elements(coalesce(e1->'sizes','[]'::jsonb)) e2
         where lower(coalesce(e1->>'name', e1->>'colour')) = lower(c->>'name')
           and e2->>'size' = s->>'size'
         limit 1;
        if exq is not null then s := jsonb_set(s, '{qty}', to_jsonb(exq::int)); end if;
      end if;
      ns := ns || jsonb_build_array(s);
    end loop;
    outc := outc || jsonb_build_array(jsonb_set(c, '{sizes}', ns));
  end loop;

  select coalesce(jsonb_agg(distinct sz), '[]'::jsonb) into allsizes
    from (select e2->>'size' as sz
            from jsonb_array_elements(outc) e1,
                 jsonb_array_elements(coalesce(e1->'sizes','[]'::jsonb)) e2) t;

  update products set
      article = p->>'article', name = p->>'name', description = p->>'description',
      brand = p->>'brand', category = p->>'category',
      product_type = coalesce(p->>'product_type', product_type),
      sub_category = coalesce(p->>'sub_category', sub_category),
      price = (p->>'price')::numeric, mrp = (p->>'mrp')::numeric,
      active = coalesce((p->>'active')::boolean, true),
      new_item = coalesce((p->>'new_item')::boolean, false),
      images = coalesce(p->'images', '[]'::jsonb),
      colours = outc, sizes = allsizes, updated_at = now()
    where id = pid;
  if not found then
    insert into products (id, article, name, description, brand, category, product_type, sub_category, price, mrp,
                          active, new_item, images, colours, sizes, updated_at)
    values (pid, p->>'article', p->>'name', p->>'description', p->>'brand', p->>'category', p->>'product_type',
            p->>'sub_category',
            (p->>'price')::numeric, (p->>'mrp')::numeric,
            coalesce((p->>'active')::boolean, true), coalesce((p->>'new_item')::boolean, false),
            coalesce(p->'images', '[]'::jsonb), outc, allsizes, now());
  end if;
  return pid;
end $$;

-- PART 2 ------------------------------------------------------------
create or replace function public._barcode_sold_bill(p_code text) returns text
language sql stable security definer set search_path = public set jit = off as $$
  with used as (
    -- bills that let go of this barcode: the empty box was used again for another pair
    select jsonb_array_elements_text(ss->'old_bills'->trim(p_code)) as bill_id
      from products p,
           jsonb_array_elements(case when jsonb_typeof(to_jsonb(p.colours)) = 'array' then to_jsonb(p.colours) else '[]'::jsonb end) cc,
           jsonb_array_elements(case when jsonb_typeof(cc->'sizes') = 'array' then cc->'sizes' else '[]'::jsonb end) ss
     where jsonb_typeof(ss->'old_bills'->trim(p_code)) = 'array'
  )
  select t.bill_no from (
    select b.bill_no::text as bill_no, b.created_at as at, b.id::text as bill_id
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
            -- a return on another bill that has this barcode itself is about that other sale
            and ( ( y->>'barcode' = trim(p_code)
                    and ( r.ref_id = b.id::text or not exists (
                      select 1 from pos_bills o,
                             jsonb_array_elements(case when jsonb_typeof(o.items) = 'array' then o.items else '[]'::jsonb end) oi
                       where o.id::text = r.ref_id
                         and trim(p_code) = any (string_to_array(replace(coalesce(oi->>'barcode', ''), ' ', ''), ',')) ) ) )
               -- older returns have no barcode: the same item of the same bill came back
               or ( coalesce(y->>'barcode', '') = '' and r.ref_id = b.id::text
                    and y->>'productId' = it->>'productId' and y->>'colour' = it->>'colour' and y->>'size' = it->>'size') ))
    union all
    -- a piece given out in an exchange is sold on that bill too, until it comes back
    select b.bill_no::text, x.created_at, b.id::text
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
     and t.bill_id not in (select u.bill_id from used u)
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

-- PART 3 ------------------------------------------------------------
create or replace function public.staff_lookup(p_token text, p_device text, p_code text) returns jsonb
language plpgsql security definer set search_path = public set jit = off as $$
declare code text := trim(coalesce(p_code,'')); r record; v_bill text;
begin
  perform _staff_session(p_token, p_device);
  if code = '' then return jsonb_build_object('found', false); end if;
  select p.id, p.article, p.name, p.mrp, p.price, c->>'name' as colour, s->>'size' as size, s->>'mrp' as smrp
    into r
    from products p,
         lateral jsonb_array_elements(case when jsonb_typeof(to_jsonb(p.colours))='array' then to_jsonb(p.colours) else '[]'::jsonb end) c,
         lateral jsonb_array_elements(case when jsonb_typeof(c->'sizes')='array' then c->'sizes' else '[]'::jsonb end) s
   where coalesce(p.active, true)
     and ( (s->>'barcode') = code
        or (jsonb_typeof(s->'barcodes')='array' and s->'barcodes' ? code) )
   limit 1;
  if found then
    v_bill := _barcode_sold_bill(code);
  else
    -- a sold piece whose item was saved again since, so the item no longer lists this barcode: its bill still knows the piece
    v_bill := _barcode_sold_bill(code);
    if v_bill is null then return jsonb_build_object('found', false); end if;
    select it->>'productId' as id, it->>'article' as article, it->>'name' as name, null::numeric as mrp, null::numeric as price,
           it->>'colour' as colour, it->>'size' as size, it->>'mrp' as smrp
      into r
      from (select l.value as it, b.created_at as at
              from pos_bills b, jsonb_array_elements(case when jsonb_typeof(b.items) = 'array' then b.items else '[]'::jsonb end) l
             where b.bill_no::text = v_bill and not coalesce(b.deleted, false)
            union all
            select l.value, x.created_at
              from returns_log x join pos_bills b on b.id::text = x.ref_id,
                   jsonb_array_elements(case when jsonb_typeof(x.items_out) = 'array' then x.items_out else '[]'::jsonb end) l
             where x.ref_type = 'BILL' and b.bill_no::text = v_bill and not coalesce(b.deleted, false)) t
     where code = any (string_to_array(replace(coalesce(it->>'barcode', ''), ' ', ''), ','))
     order by at desc limit 1;
    if not found then return jsonb_build_object('found', false); end if;
  end if;
  return jsonb_build_object('found', true, 'productId', r.id, 'article', coalesce(r.article,''),
    'name', coalesce(r.name,''), 'colour', coalesce(r.colour,''), 'size', coalesce(r.size,''),
    'mrp', coalesce(nullif(_staff_num(r.smrp), 0), nullif(_staff_num((r.mrp)::text),0), _staff_num((r.price)::text), 0), 'barcode', code,
    'stock', _staff_stock(r.id::text, r.colour, r.size),
    'sold', v_bill is not null, 'bill', coalesce(v_bill, ''));
end $$;

select case when to_regprocedure('public._barcode_off(text,text)') is not null
             and pg_get_functiondef('public.owner_upsert_product(text,jsonb)'::regprocedure) like '%old_bills%'
             and pg_get_functiondef('public._barcode_sold_bill(text)'::regprocedure) like '%old_bills%'
             and pg_get_functiondef('public.staff_lookup(text,text,text)'::regprocedure) like '%its bill still knows the piece%'
            then 'OK: update 46 is installed'
            else 'PROBLEM: update 46 did not install - send a screenshot' end as result;
