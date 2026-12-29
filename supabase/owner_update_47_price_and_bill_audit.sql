-- Owner update 47: record price / MRP / name changes of products, and the old version of every changed bill
-- Run once in Supabase SQL Editor. Safe to run again.

-- STEP 1: product details (price, MRP, name, article) go into the same audit table as barcodes and qty
create or replace function public._audit_product_details() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.product_change_audit (product_id, article, colour, size, kind, old_value, new_value)
  values (new.id, new.article, '', '', 'DETAILS',
    'price=' || coalesce(old.price::text, '-') || ' mrp=' || coalesce(old.mrp::text, '-')
      || ' name=' || coalesce(old.name, '-') || ' article=' || coalesce(old.article, '-'),
    'price=' || coalesce(new.price::text, '-') || ' mrp=' || coalesce(new.mrp::text, '-')
      || ' name=' || coalesce(new.name, '-') || ' article=' || coalesce(new.article, '-'));
  return new;
end $$;

drop trigger if exists trg_audit_product_details on public.products;
create trigger trg_audit_product_details
  after update on public.products
  for each row when (old.price is distinct from new.price or old.mrp is distinct from new.mrp
                     or old.name is distinct from new.name or old.article is distinct from new.article)
  execute function public._audit_product_details();

-- STEP 2: every change to a bill keeps the old version (items, total, customer) in its own table
create table if not exists public.bill_change_audit (
  id           bigserial primary key,
  at           timestamptz not null default now(),
  bill_id      text,
  bill_no      text,
  old_total    numeric,
  new_total    numeric,
  old_customer text,
  new_customer text,
  old_items    text,
  new_items    text
);
alter table public.bill_change_audit enable row level security;
revoke all on public.bill_change_audit from anon, authenticated;

create or replace function public._audit_bill_changes() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.bill_change_audit (bill_id, bill_no, old_total, new_total, old_customer, new_customer, old_items, new_items)
  values (new.id, new.bill_no, old.total, new.total,
          trim(coalesce(old.customer_name, '') || ' ' || coalesce(old.customer_mobile, '')),
          trim(coalesce(new.customer_name, '') || ' ' || coalesce(new.customer_mobile, '')),
          old.items::text, new.items::text);
  return new;
end $$;

drop trigger if exists trg_audit_bill_changes on public.pos_bills;
create trigger trg_audit_bill_changes
  after update on public.pos_bills
  for each row when (old.items is distinct from new.items or old.total is distinct from new.total
                     or old.customer_name is distinct from new.customer_name
                     or old.customer_mobile is distinct from new.customer_mobile)
  execute function public._audit_bill_changes();
