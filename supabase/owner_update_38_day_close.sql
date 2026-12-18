-- =====================================================================
-- Owner update 38: Day close (cash in drawer, pigmy, staff money, expenses)
-- One row per day. The owner app saves it here so it is not lost when the phone changes.
-- Safe to run again. Run once in Supabase SQL Editor.
-- =====================================================================

create table if not exists public.day_close (
  day        date primary key,
  data       jsonb not null default '{}'::jsonb,
  updated_at timestamptz not null default now()
);
alter table public.day_close enable row level security;   -- no policy: only the functions below read or write it

create or replace function public.owner_save_day_close(p_code text, p_day text, p_data jsonb)
returns void
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  insert into day_close (day, data, updated_at) values (p_day::date, coalesce(p_data, '{}'::jsonb), now())
  on conflict (day) do update set data = excluded.data, updated_at = now();
end $$;

create or replace function public.owner_list_day_close(p_code text)
returns table (day text, data jsonb)
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select to_char(d.day, 'YYYY-MM-DD'), d.data from day_close d order by d.day;
end $$;

revoke all on function public.owner_save_day_close(text, text, jsonb) from public;
revoke all on function public.owner_list_day_close(text) from public;
grant execute on function public.owner_save_day_close(text, text, jsonb) to anon, authenticated;
grant execute on function public.owner_list_day_close(text) to anon, authenticated;

select 'day close ready' as result;
