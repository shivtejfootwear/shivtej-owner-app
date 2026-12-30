-- Managers app: a short "version" of the catalog.
-- The app downloads the full catalog only when this version changed (a product added, changed, removed, or a new day,
-- because the "new" tag depends on the date). Adds one function. Nothing is deleted.

create or replace function public.staff_catalog_version(p_token text, p_device text) returns text
language plpgsql security definer set search_path = public as $$
begin
  perform _staff_session(p_token, p_device);
  return (
    select coalesce(extract(epoch from max(updated_at))::bigint, 0)::text
           || '|' || count(*)::text
           || '|' || current_date::text
    from products
  );
end $$;

revoke all on function public.staff_catalog_version(text, text) from public;
grant execute on function public.staff_catalog_version(text, text) to anon, authenticated;
