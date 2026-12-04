-- Owner update 31: push notifications for the owner app (staff bills and paid online orders).
-- Run ONCE in Supabase > SQL Editor. Safe to re-run. It only ADDS a table and one function.
-- Nothing is deleted or changed.

create table if not exists public.owner_push_devices (
  token      text primary key,            -- the Firebase push token of one owner phone
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table public.owner_push_devices enable row level security;
revoke all on public.owner_push_devices from anon, authenticated;

-- The owner app calls this with its owner code and its push token.
create or replace function public.owner_save_push_token(p_code text, p_token text) returns text
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  if coalesce(p_token, '') = '' then raise exception 'NO_TOKEN'; end if;
  insert into public.owner_push_devices (token) values (p_token)
  on conflict (token) do update set updated_at = now();
  return 'ok';
end $$;

revoke all on function public.owner_save_push_token(text, text) from public;
grant execute on function public.owner_save_push_token(text, text) to anon, authenticated;
