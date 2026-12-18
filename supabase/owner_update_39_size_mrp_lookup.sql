-- Owner update 39: Managers app scan gives the MRP of the scanned SIZE (its own MRP), not another size's.
-- Safe to run again. Run once in Supabase SQL Editor.
create or replace function public.staff_lookup(p_token text, p_device text, p_code text) returns jsonb
language plpgsql security definer set search_path = public as $$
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
  if not found then return jsonb_build_object('found', false); end if;
  v_bill := _barcode_sold_bill(code);
  return jsonb_build_object('found', true, 'productId', r.id, 'article', coalesce(r.article,''),
    'name', coalesce(r.name,''), 'colour', coalesce(r.colour,''), 'size', coalesce(r.size,''),
    'mrp', coalesce(nullif(_staff_num(r.smrp), 0), nullif(_staff_num((r.mrp)::text),0), _staff_num((r.price)::text), 0), 'barcode', code,
    'stock', _staff_stock(r.id::text, r.colour, r.size),
    'sold', v_bill is not null, 'bill', coalesce(v_bill, ''));
end $$;

select 'size mrp lookup ready' as result;
