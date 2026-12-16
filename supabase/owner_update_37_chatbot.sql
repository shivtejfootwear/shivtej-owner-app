-- =====================================================================
-- owner_update_37_chatbot.sql  (run in Supabase SQL Editor, STEP BY STEP, one step at a time)
-- Chatbot for Instagram and WhatsApp: settings, activity log and the owner app functions.
-- Nothing existing is dropped or changed. Safe to re-run.
-- Before STEP 5 you need the Supabase edge functions deployed (see the setup note at the end).
-- =====================================================================

-- STEP 1: chatbot settings (one row) and the status the bot writes (token ok, last post time)
create table if not exists public.bot_settings (
  id       int primary key default 1,
  settings jsonb not null default '{}'::jsonb,
  status   jsonb not null default '{}'::jsonb,
  constraint bot_settings_single check (id = 1)
);
alter table public.bot_settings enable row level security;   -- no policies = the public key cannot read it

insert into public.bot_settings (id, settings) values (1, '{
  "ig": {"post_on": false, "post_time": "10:00", "story_on": false, "dm_on": false,
         "price_on": false, "link_on": false, "unknown_on": true, "lang": "match"},
  "wa": {"enabled": false, "dm_on": false, "price_on": false, "link_on": false,
         "unknown_on": true, "lang": "match"},
  "ai_on": false
}'::jsonb)
on conflict (id) do nothing;

-- STEP 2: activity log (every bot action; the bot never deletes rows)
create table if not exists public.bot_log (
  id       bigserial primary key,
  at       timestamptz not null default now(),
  platform text not null,                 -- instagram | whatsapp | system
  kind     text not null,                 -- post | story | reply | needs_you | error | connect
  title    text not null default '',
  detail   text not null default '',
  result   text not null default 'ok',    -- ok | needs_you | failed | throttled
  ref      text not null default ''       -- product id (posts) or short customer id (replies)
);
create index if not exists bot_log_at on public.bot_log (at);
alter table public.bot_log enable row level security;

-- STEP 3: per-customer counter (stops one customer from filling the bot with messages)
create table if not exists public.bot_customer (
  key          text primary key,          -- platform + ":" + customer id
  window_start timestamptz not null default now(),
  hits         int not null default 0
);
alter table public.bot_customer enable row level security;

-- STEP 4: owner app functions (each one checks the owner code first, like every other owner_* function)
create or replace function public.owner_bot_get(p_code text) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return (select jsonb_build_object('settings', settings, 'status', status) from bot_settings where id = 1);
end $$;

create or replace function public.owner_bot_set(p_code text, p jsonb) returns jsonb
language plpgsql security definer set search_path = public as $$
declare v_new jsonb;
begin
  perform _owner_ok(p_code);
  if jsonb_typeof(p) is distinct from 'object' then raise exception 'BAD_SETTINGS'; end if;
  -- only these three keys can be changed from the app
  if exists (select 1 from jsonb_object_keys(p) k where k not in ('ig', 'wa', 'ai_on')) then
    raise exception 'BAD_SETTINGS';
  end if;
  -- times must look like 09:30
  if (p->'ig'->>'post_time') is not null and (p->'ig'->>'post_time') !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then
    raise exception 'BAD_SETTINGS';
  end if;
  update bot_settings set settings = settings || p where id = 1 returning settings into v_new;
  return v_new;
end $$;

create or replace function public.owner_bot_log(p_code text, p_since timestamptz) returns setof public.bot_log
language plpgsql security definer set search_path = public as $$
begin
  perform _owner_ok(p_code);
  return query select * from bot_log where at >= p_since order by id desc limit 1000;
end $$;

-- STEP 5: schedule the bot-scheduler edge function every 10 minutes (free: pg_cron + pg_net)
-- >>> Before you press RUN: replace YOUR-PROJECT-REF with your Supabase project ref
-- >>> (the part before .supabase.co in your project URL), and replace PASTE-CRON-SECRET-HERE
-- >>> with the SAME value you set as the BOT_CRON_SECRET secret (setup note, part b).
create extension if not exists pg_net;
create extension if not exists pg_cron;

select cron.schedule(
  'shivtej-bot-scheduler',
  '*/10 * * * *',
  $$ select net.http_post(
       url := 'https://YOUR-PROJECT-REF.supabase.co/functions/v1/bot-scheduler',
       headers := jsonb_build_object('Content-Type', 'application/json', 'x-cron-secret', 'PASTE-CRON-SECRET-HERE'),
       body := '{}'::jsonb
     ) $$
);

-- STEP 6: check it worked (should show 1 row with the job name and '*/10 * * * *')
select jobname, schedule, active from cron.job where jobname = 'shivtej-bot-scheduler';

-- =====================================================================
-- SETUP NOTE (you do these yourself; never paste passwords or keys into a chat)
--  a) Deploy the 3 functions with verify_jwt OFF (Meta and the scheduler do not send a login token):
--       bot-instagram, bot-whatsapp, bot-scheduler
--  b) Supabase > Edge Functions > Secrets, add these (names exact):
--       META_APP_SECRET       Meta app secret (Meta Developer > App > Settings > Basic)
--       IG_VERIFY_TOKEN       any random text you make up (used once, when Meta checks the webhook)
--       IG_ACCESS_TOKEN       Instagram / Page access token with messaging and content publish permissions
--       IG_BUSINESS_ID        your Instagram Business account id (number)
--       WA_VERIFY_TOKEN       any random text you make up (WhatsApp only, later)
--       WA_TOKEN              WhatsApp Cloud API token (later)
--       WA_PHONE_ID           WhatsApp business phone number id (later)
--       BOT_CRON_SECRET       any random long text; the same value goes into STEP 5
--       BOT_AI_KEY            OPTIONAL free AI key you create yourself (Google AI Studio free tier)
--       BOT_AI_MODEL          OPTIONAL model name, default gemini-2.0-flash
--  c) Meta: set the webhook callback URL to https://YOUR-PROJECT-REF.supabase.co/functions/v1/bot-instagram
--       with the IG_VERIFY_TOKEN you made up, and subscribe to messages.
-- =====================================================================
