-- OWNER UPDATE (barcode restore): a barcode that comes back into stock comes back on the server in the SAME step as its quantity.
--
-- Why: a sale takes its barcode off the size (owner_update_sale_barcodes), but a return, an exchange, a bill delete and a bill
-- restore only moved the quantity. So a piece came back with no barcode and showed in "No barcode pieces" again and again,
-- and the phone could not find the label it scanned ("Barcode not registered").
--
-- What this file adds (server side only; the app does not need to change for this part):
--   1) _barcodes_in(): puts barcodes back on one size. A code already held by any item, or sold on a live bill, is never added.
--   2) trigger on returns_log (after insert): a returned piece (restock) gets its barcode back; a piece given out in an exchange loses it.
--   3) trigger on pos_bills (deleted changes): a deleted bill gives its barcodes back; a restored bill takes them out again.
--   4) repair of the two pieces checked on 31 Dec 2026 (LUCKY K 12 BLACK 9 and INDUS IG-422 TAN 10). Both codes are absent from every item.
-- Quantities are not touched here. Safe to run again.
--
-- STEP 1 of 2 (run this whole file once in Supabase SQL Editor). The last line of STEP 2 says OK or PROBLEM.

create or replace function public._barcodes_in(p_product text, p_colour text, p_size text, p_codes text)
returns int
language plpgsql security definer set search_path = public as $$
declare
  prod products%rowtype;
  want text[];
  add text[] := '{}';
  cur text[];
  newcodes text[];
  c jsonb; s jsonb;
  newcols jsonb := '[]'::jsonb;
  newsizes jsonb;
  hit boolean := false;
  gained int := 0;
  w text;
begin
  want := array(select btrim(u.x) from unnest(string_to_array(coalesce(p_codes, ''), ',')) as u(x) where btrim(u.x) <> '');
  if coalesce(array_length(want, 1), 0) = 0 then return 0; end if;

  select * into prod from products where id = p_product for update;
  if not found then return 0; end if;

  -- a code that any item already holds, or that a live bill still sells, is never put back here
  foreach w in array want loop
    if not exists (
         select 1
           from products pr,
                jsonb_array_elements(case when jsonb_typeof(pr.colours) = 'array' then pr.colours else '[]'::jsonb end) pc,
                jsonb_array_elements(case when jsonb_typeof(pc->'sizes') = 'array' then pc->'sizes' else '[]'::jsonb end) ps
          where ps->>'barcode' = w
             or w in (select jsonb_array_elements_text(case when jsonb_typeof(ps->'barcodes') = 'array' then ps->'barcodes' else '[]'::jsonb end))
       )
       and _barcode_sold_bill(w) is null
    then
      add := add || w;
    end if;
  end loop;
  if coalesce(array_length(add, 1), 0) = 0 then return 0; end if;

  for c in select value from jsonb_array_elements(coalesce(prod.colours, '[]'::jsonb)) loop
    if lower(btrim(coalesce(c->>'name', c->>'colour'))) = lower(btrim(p_colour)) then
      newsizes := '[]'::jsonb;
      for s in select value from jsonb_array_elements(coalesce(c->'sizes', '[]'::jsonb)) loop
        if not hit and upper(btrim(s->>'size')) = upper(btrim(p_size)) then
          hit := true;
          -- every code this size holds now: the single barcode field and the barcode list
          cur := array(
            select distinct t.x from (
              select btrim(u.x) as x from unnest(string_to_array(coalesce(s->>'barcode', ''), ',')) as u(x)
              union all
              select btrim(v.e) from jsonb_array_elements_text(
                       case when jsonb_typeof(s->'barcodes') = 'array' then s->'barcodes' else '[]'::jsonb end) as v(e)
            ) t
            where t.x <> ''
          );
          newcodes := cur || array(select a from unnest(add) as a where not (a = any(cur)));
          gained := coalesce(array_length(newcodes, 1), 0) - coalesce(array_length(cur, 1), 0);
          if gained > 0 then
            s := jsonb_set(s, '{barcode}', to_jsonb(coalesce(nullif(btrim(s->>'barcode'), ''), newcodes[1], '')));
            s := jsonb_set(s, '{barcodes}', to_jsonb(newcodes));
          end if;
        end if;
        newsizes := newsizes || jsonb_build_array(s);
      end loop;
      c := jsonb_set(c, '{sizes}', newsizes);
    end if;
    newcols := newcols || jsonb_build_array(c);
  end loop;

  if gained > 0 then
    update products set colours = newcols, updated_at = now() where id = p_product;
  end if;
  return greatest(gained, 0);
end $$;

-- a returned piece (restock) gets its barcode back; a piece given out in an exchange loses its barcode.
-- Runs in the same transaction as the return itself, so the quantity and the barcode always change together.
create or replace function public._trg_returns_barcodes() returns trigger
language plpgsql security definer set search_path = public as $$
declare it jsonb;
begin
  if coalesce(NEW.restock, false) then
    for it in select value from jsonb_array_elements(case when jsonb_typeof(NEW.items_in) = 'array' then NEW.items_in else '[]'::jsonb end) loop
      perform _barcodes_in(it->>'productId', it->>'colour', it->>'size', it->>'barcode');
    end loop;
  end if;
  if upper(coalesce(NEW.kind, '')) = 'EXCHANGE' then
    for it in select value from jsonb_array_elements(case when jsonb_typeof(NEW.items_out) = 'array' then NEW.items_out else '[]'::jsonb end) loop
      perform _barcodes_out(it->>'productId', it->>'colour', it->>'size', it->>'barcode');
    end loop;
  end if;
  return NEW;
end $$;

drop trigger if exists trg_returns_barcodes on public.returns_log;
create trigger trg_returns_barcodes after insert on public.returns_log
  for each row execute function public._trg_returns_barcodes();

-- a deleted bill gives its barcodes back; a restored bill takes them out again (the same step as its quantity).
create or replace function public._trg_bill_barcodes() returns trigger
language plpgsql security definer set search_path = public as $$
declare it jsonb;
begin
  if OLD.deleted is distinct from NEW.deleted then
    for it in select value from jsonb_array_elements(case when jsonb_typeof(NEW.items) = 'array' then NEW.items else '[]'::jsonb end) loop
      if coalesce(NEW.deleted, false) then
        perform _barcodes_in(it->>'productId', it->>'colour', it->>'size', it->>'barcode');
      else
        perform _barcodes_out(it->>'productId', it->>'colour', it->>'size', it->>'barcode');
      end if;
    end loop;
  end if;
  return NEW;
end $$;

drop trigger if exists trg_bill_barcodes on public.pos_bills;
create trigger trg_bill_barcodes after update of deleted on public.pos_bills
  for each row execute function public._trg_bill_barcodes();

-- STEP 2 (repair, checked): the two pieces that were sold and came back without their barcode.
-- Each line returns how many barcodes were added (1 = done, 0 = already there or not allowed; check the last line).
select _barcodes_in('0a0f023a-c50c-4e88-9728-ead100b7de86', 'BLACK', '9', '2990000050274') as lucky_k12_black_9_added;
select _barcodes_in('da596a0b-e694-49fe-a04f-4c1d392c871f', 'TAN', '10', '2966243158022') as indus_ig422_tan_10_added;

select case
         when to_regprocedure('public._barcodes_in(text,text,text,text)') is not null
          and exists (select 1 from pg_trigger where tgname = 'trg_returns_barcodes' and not tgisinternal)
          and exists (select 1 from pg_trigger where tgname = 'trg_bill_barcodes' and not tgisinternal)
         then 'OK: barcodes come back with a return or a bill delete, and leave with an exchange or a restore.'
         else 'PROBLEM: barcode restore update is incomplete - send a screenshot of the error above.'
       end as status;
