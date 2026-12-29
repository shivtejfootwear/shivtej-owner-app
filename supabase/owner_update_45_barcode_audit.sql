-- Owner update 45: audit of every barcode and qty change on products
-- Run once in Supabase SQL Editor. Safe to run again.

-- STEP 1: audit table (no public access; only the database itself writes and reads it)
create table if not exists public.product_change_audit (
  id          bigserial primary key,
  at          timestamptz not null default now(),
  product_id  text,
  article     text,
  colour      text,
  size        text,
  kind        text,      -- BARCODES or QTY
  old_value   text,
  new_value   text
);
alter table public.product_change_audit enable row level security;
revoke all on public.product_change_audit from anon, authenticated;

-- STEP 2: function that writes one row per size whose barcodes or qty changed
create or replace function public._audit_product_changes() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.product_change_audit (product_id, article, colour, size, kind, old_value, new_value)
  select new.id, new.article, o.colour, o.size,
         case when o.barcodes is distinct from n.barcodes then 'BARCODES' else 'QTY' end,
         coalesce(o.barcodes::text, '[]') || ' qty=' || coalesce(o.qty, '-'),
         coalesce(n.barcodes::text, '[]') || ' qty=' || coalesce(n.qty, '-')
  from (
    select coalesce(c->>'name', c->>'colour') as colour, s->>'size' as size,
           s->>'qty' as qty, s->'barcodes' as barcodes
    from jsonb_array_elements(coalesce(old.colours, '[]'::jsonb)) c
    cross join lateral jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) s
  ) o
  join (
    select coalesce(c->>'name', c->>'colour') as colour, s->>'size' as size,
           s->>'qty' as qty, s->'barcodes' as barcodes
    from jsonb_array_elements(coalesce(new.colours, '[]'::jsonb)) c
    cross join lateral jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) s
  ) n on n.colour = o.colour and n.size = o.size
  where o.barcodes is distinct from n.barcodes or o.qty is distinct from n.qty;
  return new;
end $$;

-- STEP 3: attach the function to products (runs only when colours change)
drop trigger if exists trg_audit_product_changes on public.products;
create trigger trg_audit_product_changes
  after update on public.products
  for each row when (old.colours is distinct from new.colours)
  execute function public._audit_product_changes();
