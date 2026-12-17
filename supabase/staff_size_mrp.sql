-- Shivtej Managers: each size's own MRP and the category name for the size order.
-- Safe to run again. Run after staff_catalog_fix.sql (or after update 15).

create or replace function public.staff_catalog(p_token text, p_device text) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _staff_session(p_token, p_device);
  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'id', pj.j->>'id', 'article', coalesce(pj.j->>'article', ''), 'name', coalesce(pj.j->>'name', ''),
      'brand', coalesce(pj.j->>'brand', ''), 'category', coalesce(nullif(pj.j->>'sub_category', ''), pj.j->>'category', ''),
      'set_category', coalesce(pj.j->>'category', ''),
      'type', coalesce(pj.j->>'product_type', ''),
      'mrp', coalesce(nullif(_staff_num(pj.j->>'mrp'), 0), _staff_num(pj.j->>'price'), 0),
      'new', lower(coalesce(pj.j->>'new_item', 'false')) in ('true', 't', '1')
             and case when coalesce(pj.j->>'created_at', '') ~ '^\d{4}-\d{2}-\d{2}'
                      then (pj.j->>'created_at')::timestamptz > now() - interval '120 days' else true end,
      'description', coalesce(pj.j->>'description', ''),
      'images', case when jsonb_typeof(pj.j->'images') = 'array' then pj.j->'images' else '[]'::jsonb end,
      'colours', v.colours))
    from products p
    cross join lateral (select to_jsonb(p) as j) pj
    cross join lateral (
      select coalesce(jsonb_agg(jsonb_build_object(
          'colour', trim(coalesce(c->>'name', c->>'colour', '')),
          'images', case when jsonb_typeof(c->'images') = 'array' then c->'images' else '[]'::jsonb end,
          'sizes', (select coalesce(jsonb_agg(jsonb_build_object(
                        'size', case when jsonb_typeof(s) = 'object' then coalesce(s->>'size', '') else s #>> '{}' end,
                        'in', case when jsonb_typeof(s) = 'object' then coalesce(_staff_num(s->>'qty'), 0) > 0 else false end,
                        'mrp', case when jsonb_typeof(s) = 'object' then coalesce(_staff_num(s->>'mrp'), 0) else 0 end)), '[]'::jsonb)
                      from jsonb_array_elements(case when jsonb_typeof(c->'sizes') = 'array' then c->'sizes' else '[]'::jsonb end) s)
        )), '[]'::jsonb) as colours
        from jsonb_array_elements(case when jsonb_typeof(pj.j->'colours') = 'array' then pj.j->'colours'
                                       when jsonb_typeof(pj.j->'colours') = 'string' and left(pj.j->>'colours', 1) = '['
                                         then (pj.j->>'colours')::jsonb
                                       else '[]'::jsonb end) c
       where jsonb_typeof(c) = 'object' and trim(coalesce(c->>'name', c->>'colour', '')) <> ''
    ) v
    where lower(coalesce(pj.j->>'active', 'true')) not in ('false', 'f', '0')
      and exists (select 1 from jsonb_array_elements(v.colours) vc, jsonb_array_elements(vc->'sizes') vs
                   where (vs->>'in')::boolean)
  ), '[]'::jsonb);
end $$;

revoke all on function public.staff_catalog(text, text) from public;
grant execute on function public.staff_catalog(text, text) to anon, authenticated;

select 'staff size mrp ready' as result;
