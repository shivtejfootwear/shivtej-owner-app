-- Managers catalog: only the changed products go to the phones (not the whole catalog again).
--
-- 1. Only sizes with stock (qty > 0) are sent. Each size has its qty. Colours with no stock are not sent.
--    A product with no stock in any size is not sent at all.
-- 2. staff_catalog_changes(token, device, since): the first call (since = null) sends the whole catalog.
--    Later calls send only the products changed since the last call (10 minutes earlier, so a change that
--    committed late is not missed; the phone merges by product id, so a repeat does no harm), plus the ids of
--    products that left the catalog (no stock now, or deleted). It returns the server time "now" for the next call.
-- 3. staff_catalog (the old full call) stays, with the same shape, for Managers apps not yet updated.

-- The catalog items (same shape as before, plus qty per size). p_since = null: all products.
create or replace function public._staff_catalog_items(p_since timestamptz)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
begin
  return coalesce((
    select jsonb_agg(x.item order by x.pid)
    from (
      select pj.j->>'id' as pid,
        jsonb_build_object(
          'id', pj.j->>'id',
          'article', coalesce(pj.j->>'article', ''),
          'name', coalesce(pj.j->>'name', ''),
          'brand', coalesce(pj.j->>'brand', ''),
          'category', coalesce(nullif(pj.j->>'sub_category', ''), pj.j->>'category', ''),
          'set_category', coalesce(pj.j->>'category', ''),
          'type', coalesce(pj.j->>'product_type', ''),
          'mrp', coalesce(nullif(_staff_num(pj.j->>'mrp'), 0), _staff_num(pj.j->>'price'), 0),
          'new', lower(coalesce(pj.j->>'new_item', 'false')) in ('true', 't', '1')
                 and case when coalesce(pj.j->>'created_at', '') ~ '^\d{4}-\d{2}-\d{2}'
                          then (pj.j->>'created_at')::timestamptz > now() - interval '120 days' else true end,
          'description', coalesce(pj.j->>'description', ''),
          'images', case when jsonb_typeof(pj.j->'images') = 'array' then pj.j->'images' else '[]'::jsonb end,
          'colours', v.colours
        ) as item
      from products p
      cross join lateral (select to_jsonb(p) as j) pj
      cross join lateral (
        select case
                 when jsonb_typeof(pj.j->'colours') = 'array' then pj.j->'colours'
                 when jsonb_typeof(pj.j->'colours') = 'string' and left(pj.j->>'colours', 1) = '['
                   then (pj.j->>'colours')::jsonb
                 else '[]'::jsonb
               end as cols
      ) cc
      cross join lateral (
        select coalesce(jsonb_agg(
                 jsonb_build_object(
                   'colour', trim(coalesce(c->>'name', c->>'colour', '')),
                   'images', case when jsonb_typeof(c->'images') = 'array' then c->'images' else '[]'::jsonb end,
                   'sizes', sz.sizes
                 )), '[]'::jsonb) as colours
        from jsonb_array_elements(cc.cols) c
        cross join lateral (
          -- only sizes that have stock; each with its qty
          select coalesce(jsonb_agg(
                   jsonb_build_object('size', x.sz, 'qty', x.q, 'in', true, 'mrp', x.m)
                   order by x.ord), '[]'::jsonb) as sizes,
                 count(*) as n
          from (
            select case when jsonb_typeof(s) = 'object' then coalesce(s->>'size', '') else s #>> '{}' end as sz,
                   case when jsonb_typeof(s) = 'object' then coalesce(_staff_num(s->>'qty'), 0) else 0 end as q,
                   case when jsonb_typeof(s) = 'object' then coalesce(_staff_num(s->>'mrp'), 0) else 0 end as m,
                   ord
            from jsonb_array_elements(case when jsonb_typeof(c->'sizes') = 'array' then c->'sizes' else '[]'::jsonb end)
                 with ordinality as t(s, ord)
          ) x
          where x.q > 0 and x.sz <> ''
        ) sz
        where jsonb_typeof(c) = 'object'
          and trim(coalesce(c->>'name', c->>'colour', '')) <> ''
          and sz.n > 0
      ) v
      where lower(coalesce(pj.j->>'active', 'true')) not in ('false', 'f', '0')
        and jsonb_array_length(v.colours) > 0
        and (p_since is null or p.updated_at >= p_since)
    ) x
  ), '[]'::jsonb);
end
$function$;

-- The changes since p_since (null = everything), without the session check (the public functions check it).
create or replace function public._staff_changes(p_since timestamptz)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
declare
  v_now timestamptz := now();
  v_from timestamptz;
  v_items jsonb;
  v_removed jsonb := '[]'::jsonb;
begin
  if p_since is null then
    v_items := _staff_catalog_items(null);
  else
    v_from := p_since - interval '10 minutes';
    v_items := _staff_catalog_items(v_from);
    select coalesce(jsonb_agg(r.id order by r.id), '[]'::jsonb) into v_removed
    from (
      select p.id::text as id from products p
      where p.updated_at >= v_from
        and not exists (select 1 from jsonb_array_elements(v_items) e where e->>'id' = p.id::text)
      union
      select t.id::text from products_tombstones t where t.deleted_at >= v_from
    ) r;
  end if;
  return jsonb_build_object('now', v_now, 'products', v_items, 'removed', v_removed);
end
$function$;

-- The Managers app calls this (with its login token). since = null on the first call.
create or replace function public.staff_catalog_changes(p_token text, p_device text, p_since timestamptz default null)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
begin
  perform _staff_session(p_token, p_device);
  return _staff_changes(p_since);
end
$function$;

-- The old full call: same items as before (sizes with stock only, with qty).
create or replace function public.staff_catalog(p_token text, p_device text)
returns jsonb
language plpgsql
security definer
set search_path to 'public'
as $function$
begin
  perform _staff_session(p_token, p_device);
  return _staff_catalog_items(null);
end
$function$;

-- The Managers app gets the new function's permissions like the others.
grant execute on function public.staff_catalog_changes(text, text, timestamptz) to anon, authenticated;
