-- MANAGERS APP (sync fix): the catalog version is a hash of every product row, not the newest updated_at.
--
-- Why: products.updated_at is set to now(), which is the START time of the change's transaction. A change that commits
-- late can carry an older time than the newest one already seen, so the old version (max(updated_at)|count|date) stayed
-- the same and a Managers phone kept the old stock until some other product changed. A hash changes whenever any row changes.
--
-- Safe to run again. Installed Managers phones fetch a full catalog once after this (the version text changes).
-- STEP 1 of 1: run this whole file once in Supabase SQL Editor.

create or replace function public.staff_catalog_version(p_token text, p_device text) returns text
language sql stable security definer set search_path = public as $$
  select md5(coalesce(string_agg(to_jsonb(p)::text, E'\n' order by p.id), ''))
         || '|' || count(*)::text || '|' || current_date::text
    from products p
$$;

select 'OK: Managers catalog version is now a content hash.' as status;
