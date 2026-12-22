-- Shivtej Footwear - update 43: move product photos between Backblaze B2 and Supabase Storage.
-- Changes ONE photo link on ONE product: the exact old link is replaced by the new link in
-- images, videos and every colour's images. Nothing else on the product changes (no stock, no price).
-- Returns 1 when the link was found and changed, 0 when that product does not have the old link.

create or replace function public.owner_replace_media(p_code text, p_id text, p_old text, p_new text) returns int
language plpgsql security definer set search_path = public as $$
declare
  o text;
  nw text;
  n int := 0;
begin
  perform _owner_ok(p_code);
  if coalesce(p_old, '') = '' or coalesce(p_new, '') = '' or p_old = p_new then
    raise exception 'BAD_LINK';
  end if;
  -- the links as JSON strings, with their quotes: only an exact, whole link matches
  o := to_jsonb(p_old)::text;
  nw := to_jsonb(p_new)::text;
  update products set
    images  = replace(coalesce(images,  '[]'::jsonb)::text, o, nw)::jsonb,
    videos  = replace(coalesce(videos,  '[]'::jsonb)::text, o, nw)::jsonb,
    colours = replace(coalesce(colours, '[]'::jsonb)::text, o, nw)::jsonb,
    updated_at = now()
  where id = p_id
    and (strpos(coalesce(images,  '[]'::jsonb)::text, o) > 0
      or strpos(coalesce(videos,  '[]'::jsonb)::text, o) > 0
      or strpos(coalesce(colours, '[]'::jsonb)::text, o) > 0);
  get diagnostics n = row_count;
  return n;
end $$;

grant execute on function public.owner_replace_media(text, text, text, text) to anon, authenticated;

select 'OK: update 43 is installed' as result;
