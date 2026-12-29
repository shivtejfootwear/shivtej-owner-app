-- Owner update 47: record price / MRP changes of every size, and the old version of every changed bill
-- Run once in Supabase SQL Editor. Safe to run again. Needs owner_update_45 (product_change_audit) first.

-- STEP 1: price and MRP are kept inside each size of products.colours, so compare them size by size
create or replace function public._audit_product_prices() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.product_change_audit (product_id, article, colour, size, kind, old_value, new_value)
  select new.id, new.article, o.colour, o.size, 'PRICE',
         'mrp=' || coalesce(o.mrp, '-') || ' price=' || coalesce(o.price, '-'),
         'mrp=' || coalesce(n.mrp, '-') || ' price=' || coalesce(n.price, '-')
  from (
    select coalesce(c->>'name', c->>'colour') as colour, s->>'size' as size,
           s->>'mrp' as mrp, s->>'price' as price
    from jsonb_array_elements(coalesce(old.colours, '[]'::jsonb)) c
    cross join lateral jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) s
  ) o
  join (
    select coalesce(c->>'name', c->>'colour') as colour, s->>'size' as size,
           s->>'mrp' as mrp, s->>'price' as price
    from jsonb_array_elements(coalesce(new.colours, '[]'::jsonb)) c
    cross join lateral jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) s
  ) n on n.colour = o.colour and n.size = o.size
  where o.mrp is distinct from n.mrp or o.price is distinct from n.price;
  return new;
end $$;

drop trigger if exists trg_audit_product_prices on public.products;
create trigger trg_audit_product_prices
  after update on public.products
  for each row when (old.colours is distinct from new.colours)
  execute function public._audit_product_prices();

-- STEP 2: every change to a saved bill keeps the old version (total, payment, note, items) in its own table
create table if not exists public.bill_change_audit (
  id         bigserial primary key,
  at         timestamptz not null default now(),
  bill_id    text,
  bill_no    text,
  old_total  numeric,
  new_total  numeric,
  old_items  text,
  new_items  text,
  old_note   text,
  new_note   text
);
alter table public.bill_change_audit enable row level security;
revoke all on public.bill_change_audit from anon, authenticated;

create or replace function public._audit_bill_changes() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.bill_change_audit (bill_id, bill_no, old_total, new_total, old_items, new_items, old_note, new_note)
  values (new.id, new.bill_no, old.total, new.total, old.items::text, new.items::text, old.note, new.note);
  return new;
end $$;

drop trigger if exists trg_audit_bill_changes on public.pos_bills;
create trigger trg_audit_bill_changes
  after update on public.pos_bills
  for each row when (old.items is distinct from new.items or old.total is distinct from new.total
                     or old.note is distinct from new.note)
  execute function public._audit_bill_changes();
