-- =====================================================================
--  Buddy — Supabase schema (PostgreSQL)  ·  schema version 4
--  Mirrors the app's 28 local tables. Run once in:
--  Supabase Dashboard → SQL Editor → New query → paste → Run.
--  Safe to re-run (uses IF NOT EXISTS / CREATE OR REPLACE where possible).
-- =====================================================================


-- ---------------------------------------------------------------------
-- 1. ACCOUNTS
-- ---------------------------------------------------------------------
create table if not exists public.profiles (
  id          uuid primary key references auth.users(id) on delete cascade,
  username    text unique not null check (username ~ '^[a-z0-9_.]{3,30}$'),
  name        text not null check (char_length(name) between 1 and 40),
  bio         text check (char_length(bio) <= 150),
  status      text check (char_length(status) <= 60),
  avatar_ref  text,                       -- 'gif:a1' (built-in) or storage path in bucket "avatars"
  color       smallint not null default 0,
  private     boolean not null default false,
  created_at  timestamptz not null default now(),
  last_seen   timestamptz not null default now()
);

-- PIN codes are kept apart so nobody can list them; lookup goes through find_user_by_pin()
create table if not exists public.user_pins (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  pin     text unique not null check (pin ~ '^[0-9A-F]{8}$')
);

create table if not exists public.user_settings (
  user_id    uuid primary key references public.profiles(id) on delete cascade,
  receipts   boolean not null default true,
  bbm        boolean not null default false,
  def_timer  integer not null default 0,
  lang       text not null default 'ar' check (lang in ('ar','en')),
  theme      text check (theme in ('light','dark')),
  updated_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------
-- 2. SOCIAL GRAPH
-- ---------------------------------------------------------------------
create table if not exists public.contacts (
  owner_id   uuid not null references public.profiles(id) on delete cascade,
  other_id   uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (owner_id, other_id),
  check (owner_id <> other_id)
);
create index if not exists contacts_other_idx on public.contacts(other_id);

create table if not exists public.follows (
  follower_id uuid not null references public.profiles(id) on delete cascade,
  followee_id uuid not null references public.profiles(id) on delete cascade,
  created_at  timestamptz not null default now(),
  primary key (follower_id, followee_id),
  check (follower_id <> followee_id)
);
create index if not exists follows_followee_idx on public.follows(followee_id);

create table if not exists public.follow_requests (
  from_id    uuid not null references public.profiles(id) on delete cascade,
  to_id      uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (from_id, to_id),
  check (from_id <> to_id)
);
create index if not exists follow_requests_to_idx on public.follow_requests(to_id);

create table if not exists public.friend_requests (
  from_id    uuid not null references public.profiles(id) on delete cascade,
  to_id      uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (from_id, to_id),
  check (from_id <> to_id)
);
create index if not exists friend_requests_to_idx on public.friend_requests(to_id);

create table if not exists public.blocks (
  blocker_id uuid not null references public.profiles(id) on delete cascade,
  blocked_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker_id, blocked_id)
);

create table if not exists public.hidden_items (
  user_id    uuid not null references public.profiles(id) on delete cascade,
  item_id    text not null,
  created_at timestamptz not null default now(),
  primary key (user_id, item_id)
);

-- ---------------------------------------------------------------------
-- 3. CHATS
-- ---------------------------------------------------------------------
create table if not exists public.chats (
  id          text primary key,
  type        text not null check (type in ('dm','group','channel')),
  name        text check (char_length(name) <= 60),
  description text check (char_length(description) <= 200),
  owner_id    uuid references public.profiles(id) on delete set null,
  admin_id    uuid references public.profiles(id) on delete set null,
  avatar_ref  text,
  color       smallint not null default 0,
  ephemeral   integer not null default 0,
  verified    boolean not null default false,
  created_at  timestamptz not null default now()
);
create index if not exists chats_type_idx on public.chats(type);

create table if not exists public.chat_members (
  chat_id   text not null references public.chats(id) on delete cascade,
  user_id   uuid not null references public.profiles(id) on delete cascade,
  role      text not null default 'member' check (role in ('owner','admin','member','follower')),
  ord       integer not null default 0,
  pinned    boolean not null default false,
  joined_at timestamptz not null default now(),
  primary key (chat_id, user_id)
);
create index if not exists chat_members_user_idx on public.chat_members(user_id);

create table if not exists public.streak_days (
  chat_id text not null references public.chats(id) on delete cascade,
  day     date not null,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (chat_id, day, user_id)
);

-- ---------------------------------------------------------------------
-- 4. MESSAGES
-- ---------------------------------------------------------------------
create table if not exists public.messages (
  id          text primary key,
  chat_id     text not null references public.chats(id) on delete cascade,
  sender_id   uuid references public.profiles(id) on delete set null,   -- null = system message
  type        text not null check (type ~ '^[a-z_]{2,20}$'),   -- text, image, video, audio, doc, sticker, snap, ping, call, poll, reel, contact, location, sys…
  body        text,
  meta        jsonb not null default '{}'::jsonb,   -- type-specific fields (call status, location, contact, file name…)
  media_path  text,                                 -- object path in bucket "media" (<chat_id>/<message_id>)
  media_mime  text,
  reply_to    text references public.messages(id) on delete set null,
  expires_at  timestamptz,                          -- disappearing messages
  deleted     boolean not null default false,
  created_at  timestamptz not null default now()
);
create index if not exists messages_chat_time_idx on public.messages(chat_id, created_at desc);
create index if not exists messages_sender_idx on public.messages(sender_id);

create table if not exists public.receipts (
  message_id   text not null references public.messages(id) on delete cascade,
  user_id      uuid not null references public.profiles(id) on delete cascade,
  chat_id      text not null references public.chats(id) on delete cascade,
  delivered_at timestamptz,
  read_at      timestamptz,
  primary key (message_id, user_id)
);
create index if not exists receipts_chat_idx on public.receipts(chat_id);

create table if not exists public.reactions (
  message_id text not null references public.messages(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  chat_id    text not null references public.chats(id) on delete cascade,
  emoji      text not null check (char_length(emoji) <= 16),
  created_at timestamptz not null default now(),
  primary key (message_id, user_id)
);

create table if not exists public.poll_options (
  id         text primary key,
  message_id text not null references public.messages(id) on delete cascade,
  ord        smallint not null,
  text       text not null check (char_length(text) <= 80)
);
create index if not exists poll_options_msg_idx on public.poll_options(message_id);

create table if not exists public.poll_votes (
  option_id  text not null references public.poll_options(id) on delete cascade,
  message_id text not null references public.messages(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (option_id, user_id)
);
create index if not exists poll_votes_msg_idx on public.poll_votes(message_id);

create table if not exists public.message_views (
  message_id text not null references public.messages(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  viewed_at  timestamptz not null default now(),
  primary key (message_id, user_id)
);

create table if not exists public.snap_opens (
  message_id text not null references public.messages(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  opened_at  timestamptz not null default now(),
  primary key (message_id, user_id)
);

-- ---------------------------------------------------------------------
-- 5. CONTENT
-- ---------------------------------------------------------------------
create table if not exists public.stories (
  id         text primary key,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  media_path text not null,                         -- bucket "stories"
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '24 hours'
);
create index if not exists stories_user_idx on public.stories(user_id, created_at desc);

create table if not exists public.story_views (
  story_id  text not null references public.stories(id) on delete cascade,
  user_id   uuid not null references public.profiles(id) on delete cascade,
  viewed_at timestamptz not null default now(),
  primary key (story_id, user_id)
);

create table if not exists public.reels (
  id         text primary key,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  kind       text not null check (kind in ('video','photo','anim')),
  scene      text,
  caption    text check (char_length(caption) <= 200),
  media_path text,                                  -- bucket "reels"
  poster     text,                                  -- small JPEG data URL (≤ ~60 KB)
  views      integer not null default 0,
  created_at timestamptz not null default now()
);
create index if not exists reels_user_idx on public.reels(user_id, created_at desc);
create index if not exists reels_time_idx on public.reels(created_at desc);

create table if not exists public.reel_likes (
  reel_id    text not null references public.reels(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (reel_id, user_id)
);

create table if not exists public.reel_comments (
  id         text primary key,
  reel_id    text not null references public.reels(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  text       text not null check (char_length(text) between 1 and 200),
  created_at timestamptz not null default now()
);
create index if not exists reel_comments_reel_idx on public.reel_comments(reel_id, created_at);

create table if not exists public.reposts (
  reel_id    text not null references public.reels(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  note       text check (char_length(note) <= 120),
  created_at timestamptz not null default now(),
  primary key (reel_id, user_id)
);

-- ---------------------------------------------------------------------
-- 6. SYSTEM
-- ---------------------------------------------------------------------
create table if not exists public.reports (
  id          uuid primary key default gen_random_uuid(),
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  type        text not null check (type in ('msg','user','reel','group','channel')),
  target      text not null,
  target_user uuid references public.profiles(id) on delete set null,
  reason      text not null,
  detail      text check (char_length(detail) <= 300),
  status      text not null default 'pending' check (status in ('pending','reviewing','resolved','rejected')),
  created_at  timestamptz not null default now()
);
create index if not exists reports_status_idx on public.reports(status, created_at);

create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;

-- =====================================================================
-- HELPER FUNCTIONS (security definer: bypass RLS safely, avoid recursion)
-- =====================================================================
create or replace function private.is_member(p_chat text)
returns boolean language sql stable security definer set search_path = public as $$
  select exists(select 1 from chat_members where chat_id = p_chat and user_id = auth.uid());
$$;

create or replace function private.can_read_chat(p_chat text)
returns boolean language sql stable security definer set search_path = public as $$
  select exists(select 1 from chat_members where chat_id = p_chat and user_id = auth.uid())
      or exists(select 1 from chats where id = p_chat and type = 'channel');
$$;

create or replace function private.is_contact(p_user uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists(select 1 from contacts where owner_id = auth.uid() and other_id = p_user);
$$;

create or replace function private.is_blocked_by(p_user uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select exists(select 1 from blocks where blocker_id = p_user and blocked_id = auth.uid());
$$;

create or replace function private.can_see_user_content(p_user uuid)
returns boolean language sql stable security definer set search_path = public as $$
  select p_user = auth.uid()
      or (not exists(select 1 from blocks where blocker_id = p_user and blocked_id = auth.uid())
          and ( not (select private from profiles where id = p_user)
                or exists(select 1 from follows where follower_id = auth.uid() and followee_id = p_user)
                or exists(select 1 from contacts where owner_id = auth.uid() and other_id = p_user)));
$$;

-- New sign-up → profile, PIN and settings (works for email, Google and Apple sign-ins)
create or replace function public.handle_new_user()
returns trigger language plpgsql security definer set search_path = public as $$
declare
  base text;
  uname text;
  p text;
  i int := 0;
begin
  base := lower(regexp_replace(coalesce(new.raw_user_meta_data->>'username',
                                        split_part(coalesce(new.email, 'user'), '@', 1)), '[^a-z0-9_.]', '', 'g'));
  if char_length(base) < 3 then base := base || 'user'; end if;
  base := left(base, 24);
  uname := base;
  while exists(select 1 from profiles where username = uname) loop
    i := i + 1; uname := left(base, 24) || i::text;
  end loop;
  insert into profiles(id, username, name, avatar_ref, color)
  values (new.id, uname,
          left(coalesce(new.raw_user_meta_data->>'name', new.raw_user_meta_data->>'full_name', uname), 40),
          new.raw_user_meta_data->>'avatar_url',
          (floor(random()*7))::smallint);
  loop
    p := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 8));
    exit when not exists(select 1 from user_pins where pin = p);
  end loop;
  insert into user_pins(user_id, pin) values (new.id, p);
  insert into user_settings(user_id) values (new.id);
  return new;
end $$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();

-- Mutual follow ⇒ friends (both directions)
create or replace function public.follow_makes_friends()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  if exists(select 1 from follows where follower_id = new.followee_id and followee_id = new.follower_id) then
    insert into contacts(owner_id, other_id) values (new.follower_id, new.followee_id), (new.followee_id, new.follower_id)
      on conflict do nothing;
  end if;
  return new;
end $$;
drop trigger if exists follows_mutual on public.follows;
create trigger follows_mutual after insert on public.follows
  for each row execute function public.follow_makes_friends();

-- =====================================================================
-- RPC (called from the app with supabase.rpc)
-- =====================================================================
create or replace function public.my_pin() returns text
language sql stable security definer set search_path = public as $$
  select pin from user_pins where user_id = auth.uid();
$$;

create or replace function public.find_user_by_pin(p_pin text)
returns setof profiles language sql stable security definer set search_path = public as $$
  select pr.* from profiles pr join user_pins up on up.user_id = pr.id
  where up.pin = upper(p_pin) and pr.id <> auth.uid();
$$;

create or replace function public.add_contact_by_pin(p_pin text)
returns uuid language plpgsql security definer set search_path = public as $$
declare target uuid;
begin
  select user_id into target from user_pins where pin = upper(p_pin);
  if target is null then raise exception 'PIN_NOT_FOUND'; end if;
  if target = auth.uid() then raise exception 'OWN_PIN'; end if;
  if exists(select 1 from blocks where blocker_id = target and blocked_id = auth.uid()) then raise exception 'PIN_NOT_FOUND'; end if;
  insert into contacts(owner_id, other_id) values (auth.uid(), target), (target, auth.uid()) on conflict do nothing;
  return target;
end $$;

create or replace function public.accept_friend_request(p_from uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not exists(select 1 from friend_requests where from_id = p_from and to_id = auth.uid()) then
    raise exception 'NO_REQUEST';
  end if;
  delete from friend_requests where from_id = p_from and to_id = auth.uid();
  insert into contacts(owner_id, other_id) values (auth.uid(), p_from), (p_from, auth.uid()) on conflict do nothing;
end $$;

create or replace function public.approve_follow_request(p_from uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not exists(select 1 from follow_requests where from_id = p_from and to_id = auth.uid()) then
    raise exception 'NO_REQUEST';
  end if;
  delete from follow_requests where from_id = p_from and to_id = auth.uid();
  insert into follows(follower_id, followee_id) values (p_from, auth.uid()) on conflict do nothing;
end $$;

-- Create a chat or update its details/membership (the app calls this on every chat save)
create or replace function public.sync_chat(p jsonb, p_members uuid[])
returns void language plpgsql security definer set search_path = public as $$
declare
  me uuid := auth.uid();
  cid text := p->>'id';
  ctype text := p->>'type';
  existing chats%rowtype;
  m uuid;
  i int := 0;
begin
  if me is null then raise exception 'NOT_AUTHENTICATED'; end if;
  select * into existing from chats where id = cid;

  if not found then
    if not (me = any(p_members)) then raise exception 'CREATOR_NOT_MEMBER'; end if;
    if ctype = 'channel' and array_length(p_members, 1) > 1 then p_members := array[me]; end if;
    insert into chats(id, type, name, description, owner_id, admin_id, avatar_ref, color, ephemeral)
    values (cid, ctype, p->>'name', p->>'description', me,
            case when ctype = 'group' then me end, p->>'avatar_ref',
            coalesce((p->>'color')::smallint, 0), coalesce((p->>'ephemeral')::int, 0));
    foreach m in array p_members loop
      if m <> me and ctype <> 'channel' and not exists(select 1 from contacts where owner_id = me and other_id = m) then
        raise exception 'NOT_A_CONTACT %', m;
      end if;
      insert into chat_members(chat_id, user_id, role, ord)
      values (cid, m, case when m = me then (case when ctype = 'dm' then 'member' else 'owner' end) else 'member' end, i)
      on conflict do nothing;
      i := i + 1;
    end loop;
    return;
  end if;

  -- channel: a non-member may only follow (add self) / unfollow (remove self)
  if existing.type = 'channel' and existing.owner_id <> me then
    if me = any(p_members) then
      insert into chat_members(chat_id, user_id, role) values (cid, me, 'follower') on conflict do nothing;
    else
      delete from chat_members where chat_id = cid and user_id = me;
    end if;
    return;
  end if;

  if not exists(select 1 from chat_members where chat_id = cid and user_id = me) then
    raise exception 'NOT_A_MEMBER';
  end if;

  -- leaving: caller not in the new member list
  if not (me = any(p_members)) then
    delete from chat_members where chat_id = cid and user_id = me;
    return;
  end if;

  update chats set
    name        = coalesce(p->>'name', name),
    description = coalesce(p->>'description', description),
    avatar_ref  = coalesce(p->>'avatar_ref', avatar_ref),
    ephemeral   = coalesce((p->>'ephemeral')::int, ephemeral)
  where id = cid;

  -- add new members (must be the caller's contacts)
  select coalesce(max(ord), 0) + 1 into i from chat_members where chat_id = cid;
  foreach m in array p_members loop
    if not exists(select 1 from chat_members where chat_id = cid and user_id = m) then
      if not exists(select 1 from contacts where owner_id = me and other_id = m) then
        raise exception 'NOT_A_CONTACT %', m;
      end if;
      insert into chat_members(chat_id, user_id, role, ord) values (cid, m, 'member', i);
      i := i + 1;
    end if;
  end loop;
end $$;

create or replace function public.bump_reel_view(p_id text)
returns void language sql security definer set search_path = public as $$
  update reels set views = views + 1 where id = p_id and private.can_see_user_content(user_id);
$$;

grant execute on function public.my_pin(), public.find_user_by_pin(text), public.add_contact_by_pin(text),
  public.accept_friend_request(uuid), public.approve_follow_request(uuid), public.sync_chat(jsonb, uuid[]),
  public.bump_reel_view(text), private.is_member(text), private.can_read_chat(text), private.is_contact(uuid),
  private.is_blocked_by(uuid), private.can_see_user_content(uuid) to authenticated;

-- =====================================================================
-- ROW LEVEL SECURITY
-- =====================================================================
alter table public.profiles        enable row level security;
alter table public.user_pins       enable row level security;
alter table public.user_settings   enable row level security;
alter table public.contacts        enable row level security;
alter table public.follows         enable row level security;
alter table public.follow_requests enable row level security;
alter table public.friend_requests enable row level security;
alter table public.blocks          enable row level security;
alter table public.hidden_items    enable row level security;
alter table public.chats           enable row level security;
alter table public.chat_members    enable row level security;
alter table public.streak_days     enable row level security;
alter table public.messages        enable row level security;
alter table public.receipts        enable row level security;
alter table public.reactions       enable row level security;
alter table public.poll_options    enable row level security;
alter table public.poll_votes      enable row level security;
alter table public.message_views   enable row level security;
alter table public.snap_opens      enable row level security;
alter table public.stories         enable row level security;
alter table public.story_views     enable row level security;
alter table public.reels           enable row level security;
alter table public.reel_likes      enable row level security;
alter table public.reel_comments   enable row level security;
alter table public.reposts         enable row level security;
alter table public.reports         enable row level security;

-- drop old policies so the script can be re-run
do $$ declare r record; begin
  for r in select policyname, tablename from pg_policies where schemaname = 'public' and policyname like 'bd_%' loop
    execute format('drop policy %I on public.%I', r.policyname, r.tablename);
  end loop;
end $$;

-- profiles: public directory for signed-in users; edit only your own
create policy bd_profiles_read   on public.profiles for select to authenticated using (true);
create policy bd_profiles_update on public.profiles for update to authenticated using (id = auth.uid()) with check (id = auth.uid());
-- user_pins: only your own row (others use find_user_by_pin)
create policy bd_pins_read on public.user_pins for select to authenticated using (user_id = auth.uid());
-- settings
create policy bd_settings_all on public.user_settings for all to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- contacts: read rows that involve you; remove yourself; creation only via RPC/trigger
create policy bd_contacts_read   on public.contacts for select to authenticated using (owner_id = auth.uid() or other_id = auth.uid());
create policy bd_contacts_delete on public.contacts for delete to authenticated using (owner_id = auth.uid());

-- follows: public graph; follow directly only public, non-blocking accounts
create policy bd_follows_read   on public.follows for select to authenticated using (true);
create policy bd_follows_insert on public.follows for insert to authenticated
  with check (follower_id = auth.uid()
              and not (select private from profiles where id = followee_id)
              and not private.is_blocked_by(followee_id));
create policy bd_follows_delete on public.follows for delete to authenticated using (follower_id = auth.uid() or followee_id = auth.uid());

create policy bd_freq_read   on public.follow_requests for select to authenticated using (from_id = auth.uid() or to_id = auth.uid());
create policy bd_freq_insert on public.follow_requests for insert to authenticated with check (from_id = auth.uid() and not private.is_blocked_by(to_id));
create policy bd_freq_delete on public.follow_requests for delete to authenticated using (from_id = auth.uid() or to_id = auth.uid());

create policy bd_frreq_read   on public.friend_requests for select to authenticated using (from_id = auth.uid() or to_id = auth.uid());
create policy bd_frreq_insert on public.friend_requests for insert to authenticated with check (from_id = auth.uid() and not private.is_blocked_by(to_id));
create policy bd_frreq_delete on public.friend_requests for delete to authenticated using (from_id = auth.uid() or to_id = auth.uid());

create policy bd_blocks_all on public.blocks       for all to authenticated using (blocker_id = auth.uid()) with check (blocker_id = auth.uid());
create policy bd_hidden_all on public.hidden_items for all to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- chats: members read; channels are discoverable; writes go through sync_chat()
create policy bd_chats_read on public.chats for select to authenticated using (private.can_read_chat(id));
create policy bd_members_read on public.chat_members for select to authenticated using (private.can_read_chat(chat_id));
create policy bd_members_pin  on public.chat_members for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy bd_streak_read  on public.streak_days for select to authenticated using (private.is_member(chat_id));
create policy bd_streak_ins   on public.streak_days for insert to authenticated with check (user_id = auth.uid() and private.is_member(chat_id));

-- messages: members read (channels: everyone), expired disappearing messages are hidden
create policy bd_msg_read on public.messages for select to authenticated
  using (private.can_read_chat(chat_id) and (expires_at is null or expires_at > now()));
create policy bd_msg_insert on public.messages for insert to authenticated
  with check (private.is_member(chat_id)
              and ((sender_id = auth.uid()) or (sender_id is null and type = 'sys'))
              and (not exists(select 1 from chats c where c.id = chat_id and c.type = 'channel')
                   or exists(select 1 from chats c where c.id = chat_id and c.owner_id = auth.uid())));
create policy bd_msg_update on public.messages for update to authenticated using (sender_id = auth.uid()) with check (sender_id = auth.uid());
create policy bd_msg_delete on public.messages for delete to authenticated using (sender_id = auth.uid());

-- per-user message state: write your own row, members read
create policy bd_rc_read on public.receipts for select to authenticated using (private.is_member(chat_id));
create policy bd_rc_ins  on public.receipts for insert to authenticated with check (user_id = auth.uid() and private.is_member(chat_id));
create policy bd_rc_upd  on public.receipts for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

create policy bd_rx_read on public.reactions for select to authenticated using (private.can_read_chat(chat_id));
create policy bd_rx_ins  on public.reactions for insert to authenticated with check (user_id = auth.uid() and private.can_read_chat(chat_id));
create policy bd_rx_upd  on public.reactions for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy bd_rx_del  on public.reactions for delete to authenticated using (user_id = auth.uid());

create policy bd_po_read on public.poll_options for select to authenticated
  using (exists(select 1 from messages m where m.id = message_id and private.can_read_chat(m.chat_id)));
create policy bd_po_ins on public.poll_options for insert to authenticated
  with check (exists(select 1 from messages m where m.id = message_id and m.sender_id = auth.uid()));

create policy bd_pv_read on public.poll_votes for select to authenticated
  using (exists(select 1 from messages m where m.id = message_id and private.can_read_chat(m.chat_id)));
create policy bd_pv_ins on public.poll_votes for insert to authenticated
  with check (user_id = auth.uid() and exists(select 1 from messages m where m.id = message_id and private.can_read_chat(m.chat_id)));
create policy bd_pv_del on public.poll_votes for delete to authenticated using (user_id = auth.uid());

create policy bd_mv_read on public.message_views for select to authenticated
  using (exists(select 1 from messages m where m.id = message_id and private.can_read_chat(m.chat_id)));
create policy bd_mv_ins on public.message_views for insert to authenticated
  with check (user_id = auth.uid() and exists(select 1 from messages m where m.id = message_id and private.can_read_chat(m.chat_id)));

create policy bd_so_read on public.snap_opens for select to authenticated
  using (exists(select 1 from messages m where m.id = message_id and private.is_member(m.chat_id)));
create policy bd_so_ins on public.snap_opens for insert to authenticated
  with check (user_id = auth.uid() and exists(select 1 from messages m where m.id = message_id and private.is_member(m.chat_id)));

-- stories: you and your friends, for 24 h
create policy bd_st_read on public.stories for select to authenticated
  using (expires_at > now() and (user_id = auth.uid() or (private.is_contact(user_id) and not private.is_blocked_by(user_id))));
create policy bd_st_ins on public.stories for insert to authenticated with check (user_id = auth.uid());
create policy bd_st_del on public.stories for delete to authenticated using (user_id = auth.uid());
create policy bd_sv_read on public.story_views for select to authenticated
  using (user_id = auth.uid() or exists(select 1 from stories s where s.id = story_id and s.user_id = auth.uid()));
create policy bd_sv_ins on public.story_views for insert to authenticated with check (user_id = auth.uid());

-- reels: public unless the owner is private (then followers/friends only)
create policy bd_rl_read on public.reels for select to authenticated using (private.can_see_user_content(user_id));
create policy bd_rl_ins  on public.reels for insert to authenticated with check (user_id = auth.uid());
create policy bd_rl_upd  on public.reels for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy bd_rl_del  on public.reels for delete to authenticated using (user_id = auth.uid());

create policy bd_lk_read on public.reel_likes for select to authenticated using (true);
create policy bd_lk_ins  on public.reel_likes for insert to authenticated with check (user_id = auth.uid());
create policy bd_lk_del  on public.reel_likes for delete to authenticated using (user_id = auth.uid());

create policy bd_cm_read on public.reel_comments for select to authenticated using (true);
create policy bd_cm_ins  on public.reel_comments for insert to authenticated with check (user_id = auth.uid());
create policy bd_cm_del  on public.reel_comments for delete to authenticated
  using (user_id = auth.uid() or exists(select 1 from reels r where r.id = reel_id and r.user_id = auth.uid()));

create policy bd_rp_read on public.reposts for select to authenticated using (true);
create policy bd_rp_ins  on public.reposts for insert to authenticated with check (user_id = auth.uid());
create policy bd_rp_upd  on public.reposts for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy bd_rp_del  on public.reposts for delete to authenticated using (user_id = auth.uid());

-- reports: file your own and see their status (moderators use the service role)
create policy bd_rep_read on public.reports for select to authenticated using (reporter_id = auth.uid());
create policy bd_rep_ins  on public.reports for insert to authenticated with check (reporter_id = auth.uid());

-- =====================================================================
-- STORAGE BUCKETS  (avatars public · media / stories / reels private)
-- object paths:  avatars/<user_id>/…   media/<chat_id>/<message_id>
--                stories/<user_id>/<story_id>   reels/<user_id>/<reel_id>
-- =====================================================================
insert into storage.buckets (id, name, public) values
  ('avatars','avatars', true), ('media','media', false), ('stories','stories', false), ('reels','reels', false)
on conflict (id) do nothing;

do $$ declare r record; begin
  for r in select policyname from pg_policies where schemaname = 'storage' and tablename = 'objects' and policyname like 'bd_%' loop
    execute format('drop policy %I on storage.objects', r.policyname);
  end loop;
end $$;

create policy bd_av_read  on storage.objects for select to authenticated using (bucket_id = 'avatars');
create policy bd_av_write on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);
create policy bd_av_upd   on storage.objects for update to authenticated
  using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

create policy bd_md_read  on storage.objects for select to authenticated
  using (bucket_id = 'media' and private.can_read_chat((storage.foldername(name))[1]));
create policy bd_md_write on storage.objects for insert to authenticated
  with check (bucket_id = 'media' and private.is_member((storage.foldername(name))[1]));

create policy bd_sto_read  on storage.objects for select to authenticated
  using (bucket_id = 'stories' and ((storage.foldername(name))[1] = auth.uid()::text
         or private.is_contact(((storage.foldername(name))[1])::uuid)));
create policy bd_sto_write on storage.objects for insert to authenticated
  with check (bucket_id = 'stories' and (storage.foldername(name))[1] = auth.uid()::text);

create policy bd_rls_read  on storage.objects for select to authenticated
  using (bucket_id = 'reels' and private.can_see_user_content(((storage.foldername(name))[1])::uuid));
create policy bd_rls_write on storage.objects for insert to authenticated
  with check (bucket_id = 'reels' and (storage.foldername(name))[1] = auth.uid()::text);

-- =====================================================================
-- REALTIME  (live delivery to the app; RLS still applies)
-- =====================================================================
do $$
declare t text;
begin
  foreach t in array array['messages','receipts','reactions','poll_votes','message_views','snap_opens',
                           'chats','chat_members','contacts','follows','follow_requests','friend_requests',
                           'stories','story_views','reels','reel_likes','reel_comments','reposts'] loop
    if not exists(select 1 from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = t) then
      execute format('alter publication supabase_realtime add table public.%I', t);
    end if;
  end loop;
end $$;

-- =====================================================================
-- PRIVILEGES + private schema for internal RLS helpers (not callable via the API)
-- =====================================================================
grant usage on schema public to authenticated;
grant select, insert, update, delete on all tables in schema public to authenticated;
revoke truncate, references, trigger on all tables in schema public from authenticated, anon;
revoke all on all tables in schema public from anon;
create or replace function public.bump_reel_view(p_id text)
returns void language sql security definer set search_path = public as $$
  update reels set views = views + 1 where id = p_id and private.can_see_user_content(user_id);
$$;
revoke execute on function public.bump_reel_view(text) from public, anon;
grant execute on function public.bump_reel_view(text) to authenticated;

-- =====================================================================
-- PRIVATE REALTIME CHANNELS (call signaling + personal change feed)
--   db:<uid>  — only the owner may listen
--   sig:<uid> — only the owner may listen; only their contacts may send
-- After running: Realtime → Settings → turn OFF "Allow public access".
-- =====================================================================
do $$ begin
  if exists(select 1 from pg_namespace where nspname = 'realtime') then
    execute 'drop policy if exists bd_rt_receive on realtime.messages';
    execute 'drop policy if exists bd_rt_send on realtime.messages';
    execute $p$create policy bd_rt_receive on realtime.messages for select to authenticated
      using ((select realtime.topic()) in ('sig:' || (select auth.uid())::text, 'db:' || (select auth.uid())::text))$p$;
    execute $p$create policy bd_rt_send on realtime.messages for insert to authenticated
      with check (realtime.messages.extension = 'broadcast' and (select realtime.topic()) like 'sig:%'
        and exists (select 1 from public.contacts c where c.owner_id = (select auth.uid())
                    and c.other_id::text = substr((select realtime.topic()), 5)))$p$;
  end if;
end $$;

-- =====================================================================
-- ACCOUNT DELETION (in-app "Delete account")
-- =====================================================================
create or replace function public.delete_my_account()
returns void language plpgsql security definer set search_path = public as $$
declare me uuid := auth.uid();
begin
  if me is null then raise exception 'NOT_AUTHENTICATED'; end if;
  delete from messages where sender_id = me;
  delete from chats where owner_id = me and type in ('group','channel');
  delete from chats c where c.type = 'dm' and exists(select 1 from chat_members m where m.chat_id = c.id and m.user_id = me);
  delete from auth.users where id = me;
end $$;
revoke execute on function public.delete_my_account() from public, anon;
grant execute on function public.delete_my_account() to authenticated;

drop policy if exists bd_obj_delete_own on storage.objects;
do $$ begin
  if exists(select 1 from information_schema.columns where table_schema='storage' and table_name='objects' and column_name='owner_id') then
    execute $p$create policy bd_obj_delete_own on storage.objects for delete to authenticated
      using (bucket_id in ('avatars','media','stories','reels') and owner_id = (select auth.uid())::text)$p$;
  end if;
end $$;

-- =====================================================================
-- MUTUAL FRIEND REQUESTS: two people who ask each other become friends at once
-- =====================================================================
create or replace function public.friend_request_mutual()
returns trigger language plpgsql security definer set search_path = public as $$
begin
  if exists(select 1 from blocks where blocker_id = new.to_id and blocked_id = new.from_id) then
    raise exception 'BLOCKED' using errcode = '42501';
  end if;
  if exists(select 1 from friend_requests where from_id = new.to_id and to_id = new.from_id) then
    delete from friend_requests where (from_id = new.to_id and to_id = new.from_id) or (from_id = new.from_id and to_id = new.to_id);
    insert into contacts(owner_id, other_id) values (new.from_id, new.to_id), (new.to_id, new.from_id) on conflict do nothing;
    return null;
  end if;
  if exists(select 1 from contacts where owner_id = new.from_id and other_id = new.to_id) then return null; end if;
  return new;
end $$;
revoke execute on function public.friend_request_mutual() from public, anon, authenticated;
drop trigger if exists friend_requests_mutual on public.friend_requests;
create trigger friend_requests_mutual before insert on public.friend_requests
  for each row execute function public.friend_request_mutual();

-- =====================================================================
-- RICH STORIES: photo / video / text / music, with animated text overlays
-- =====================================================================
alter table public.stories add column if not exists kind text not null default 'image' check (kind in ('image','video','text','music'));
alter table public.stories add column if not exists meta jsonb not null default '{}'::jsonb;
alter table public.stories add column if not exists video_path text;
alter table public.stories add column if not exists audio_path text;

-- =====================================================================
-- DISAPPEARING MESSAGES (server-enforced) + PUSH NOTIFICATIONS
-- =====================================================================
create or replace function public.message_apply_timer()
returns trigger language plpgsql security definer set search_path = public as $$
declare eph int;
begin
  if new.expires_at is null and new.type <> 'sys' then
    select ephemeral into eph from chats where id = new.chat_id;
    if eph is not null and eph > 0 then new.expires_at := now() + make_interval(secs => eph); end if;
  end if;
  return new;
end $$;
revoke execute on function public.message_apply_timer() from public, anon, authenticated;
drop trigger if exists messages_timer on public.messages;
create trigger messages_timer before insert on public.messages for each row execute function public.message_apply_timer();

create or replace function public.start_read_timer(p_ids text[])
returns void language sql security definer set search_path = public as $$
  update messages m set expires_at = now() + interval '10 seconds'
  where m.id = any(p_ids) and m.expires_at is null and m.sender_id is distinct from auth.uid()
    and exists(select 1 from chats c where c.id = m.chat_id and c.ephemeral = -1)
    and exists(select 1 from chat_members cm where cm.chat_id = m.chat_id and cm.user_id = auth.uid());
$$;
revoke execute on function public.start_read_timer(text[]) from public, anon;
grant execute on function public.start_read_timer(text[]) to authenticated;

create table if not exists public.push_subscriptions (
  endpoint text primary key, user_id uuid not null references public.profiles(id) on delete cascade,
  p256dh text not null, auth text not null, ua text, created_at timestamptz not null default now());
create index if not exists push_subscriptions_user_idx on public.push_subscriptions(user_id);
alter table public.push_subscriptions enable row level security;
drop policy if exists bd_push_own on public.push_subscriptions;
create policy bd_push_own on public.push_subscriptions for all to authenticated using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
grant select, insert, update, delete on public.push_subscriptions to authenticated;

create table if not exists private.app_config (key text primary key, value text not null);
revoke all on private.app_config from public, anon, authenticated;
-- After running this file, store the keys once (generate a VAPID key pair):
--   insert into private.app_config values ('vapid_public','…'),('vapid_private','…'),('vapid_subject','mailto:you@example.com'),('push_secret','<random>');
create or replace function public.push_config() returns table(key text, value text) language sql stable security definer set search_path = private as $$
  select key, value from private.app_config where key in ('vapid_public','vapid_private','vapid_subject','push_secret'); $$;
revoke execute on function public.push_config() from public, anon, authenticated;
do $$ begin execute 'grant execute on function public.push_config() to service_role'; exception when others then null; end $$;
create or replace function public.vapid_public_key() returns text language sql stable security definer set search_path = private as $$
  select value from private.app_config where key = 'vapid_public'; $$;
revoke execute on function public.vapid_public_key() from public, anon;
grant execute on function public.vapid_public_key() to authenticated;

-- new message → Edge Function "push" (needs pg_net; deploy supabase/functions/push first)
do $do$ begin
  create extension if not exists pg_net schema extensions;
  execute $f$create or replace function public.message_push() returns trigger language plpgsql security definer set search_path = public as $b$
  declare sec text; begin
    if new.type = 'sys' then return null; end if;
    select value into sec from private.app_config where key = 'push_secret'; if sec is null then return null; end if;
    perform net.http_post(url := 'https://vrbdtccuggxenctsowwg.supabase.co/functions/v1/push',
      headers := jsonb_build_object('Content-Type','application/json','x-buddy-secret',sec),
      body := jsonb_build_object('type','message','id',new.id,'chat_id',new.chat_id,'sender_id',new.sender_id,'msg_type',new.type,'body',left(coalesce(new.body,''),140),'meta',new.meta - 'media'));
    return null; end $b$$f$;
  execute 'drop trigger if exists messages_push on public.messages';
  execute 'create trigger messages_push after insert on public.messages for each row execute function public.message_push()';
exception when others then raise notice 'push trigger skipped: %', sqlerrm; end $do$;

-- remove expired messages every minute (needs pg_cron)
do $$ begin
  create extension if not exists pg_cron;
  perform cron.unschedule(jobid) from cron.job where jobname = 'buddy_expire_messages';
  perform cron.schedule('buddy_expire_messages', '* * * * *', 'delete from public.messages where expires_at is not null and expires_at < now() - interval ''1 minute''');
exception when others then raise notice 'cron skipped: %', sqlerrm; end $$;

-- server-side functions run as service_role (bypasses RLS) — needs table access too
do $do$ begin
  execute 'grant usage on schema public to service_role';
  execute 'grant all on all tables in schema public to service_role';
  execute 'grant all on all sequences in schema public to service_role';
  execute 'alter default privileges in schema public grant all on tables to service_role';
exception when others then raise notice 'service_role grants skipped: %', sqlerrm; end $do$;
alter default privileges in schema public grant select, insert, update, delete on tables to authenticated;

-- Done ✓  — 26 tables + Supabase Auth (accounts) + Storage (media) = the app's 28 local tables.

-- ===== 16. push subscriptions: one phone = one subscription, owned by whoever is signed in on it now =====
create or replace function public.save_push_subscription(p_endpoint text, p_p256dh text, p_auth text, p_ua text default null)
returns boolean language plpgsql security definer set search_path = '' as $$
declare me uuid := (select auth.uid());
begin
  if me is null or p_endpoint is null or p_endpoint !~ '^https://' or length(p_endpoint) > 1000 then return false; end if;
  insert into public.push_subscriptions(endpoint, user_id, p256dh, auth, ua, created_at)
  values (p_endpoint, me, p_p256dh, p_auth, left(p_ua, 120), now())
  on conflict (endpoint) do update set user_id = excluded.user_id, p256dh = excluded.p256dh, auth = excluded.auth, ua = excluded.ua, created_at = now();
  return true;
end $$;
revoke all on function public.save_push_subscription(text,text,text,text) from public, anon;
grant execute on function public.save_push_subscription(text,text,text,text) to authenticated;
create or replace function public.has_push_subscription(p_endpoint text)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists(select 1 from public.push_subscriptions where endpoint = p_endpoint and user_id = (select auth.uid()));
$$;
revoke all on function public.has_push_subscription(text) from public, anon;
grant execute on function public.has_push_subscription(text) to authenticated;
-- ===== 17. group admins (WhatsApp-style) + yellow / red cards =====
create table if not exists public.group_cards (
  chat_id    text not null references public.chats(id) on delete cascade,
  user_id    uuid not null references public.profiles(id) on delete cascade,
  yellow     smallint not null default 0 check (yellow between 0 and 3),
  red        boolean not null default false,
  red_at     timestamptz,
  updated_at timestamptz not null default now(),
  primary key (chat_id, user_id));
alter table public.group_cards enable row level security;
drop policy if exists bd_cards_read on public.group_cards;
create policy bd_cards_read on public.group_cards for select to authenticated using (private.is_member(chat_id));
grant select on public.group_cards to authenticated;
do $$ begin execute 'grant all on public.group_cards to service_role'; exception when others then null; end $$;
do $$ begin
  if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='group_cards') then
    alter publication supabase_realtime add table public.group_cards; end if;
exception when others then null; end $$;

create or replace function private.is_group_admin(p_chat text, p_user uuid default null)
returns boolean language sql stable security definer set search_path = public as $$
  select exists(select 1 from chat_members m join chats c on c.id = m.chat_id
                where m.chat_id = p_chat and m.user_id = coalesce(p_user, auth.uid()) and c.type = 'group'
                  and (m.role in ('owner','admin') or c.admin_id = m.user_id or c.owner_id = m.user_id));
$$;
grant execute on function private.is_group_admin(text, uuid) to authenticated;

-- a red-carded member can no longer post
drop policy if exists bd_msg_insert on public.messages;
create policy bd_msg_insert on public.messages for insert to authenticated
  with check (private.is_member(chat_id)
              and ((sender_id = auth.uid()) or (sender_id is null and type = 'sys'))
              and (not exists(select 1 from chats c where c.id = chat_id and c.type = 'channel')
                   or exists(select 1 from chats c where c.id = chat_id and c.owner_id = auth.uid()))
              and not exists(select 1 from group_cards g where g.chat_id = messages.chat_id and g.user_id = auth.uid() and g.red));

-- only admins may rename, change the photo/description or add members of a group
create or replace function public.sync_chat(p jsonb, p_members uuid[])
returns void language plpgsql security definer set search_path = public as $$
declare
  me uuid := auth.uid();
  cid text := p->>'id';
  ctype text := p->>'type';
  existing chats%rowtype;
  m uuid;
  i int := 0;
  adm boolean;
begin
  if me is null then raise exception 'NOT_AUTHENTICATED'; end if;
  select * into existing from chats where id = cid;

  if not found then
    if not (me = any(p_members)) then raise exception 'CREATOR_NOT_MEMBER'; end if;
    if ctype = 'channel' and array_length(p_members, 1) > 1 then p_members := array[me]; end if;
    insert into chats(id, type, name, description, owner_id, admin_id, avatar_ref, color, ephemeral)
    values (cid, ctype, p->>'name', p->>'description', me,
            case when ctype = 'group' then me end, p->>'avatar_ref',
            coalesce((p->>'color')::smallint, 0), coalesce((p->>'ephemeral')::int, 0));
    foreach m in array p_members loop
      if m <> me and ctype <> 'channel' and not exists(select 1 from contacts where owner_id = me and other_id = m) then
        raise exception 'NOT_A_CONTACT %', m;
      end if;
      insert into chat_members(chat_id, user_id, role, ord)
      values (cid, m, case when m = me then (case when ctype = 'dm' then 'member' else 'owner' end) else 'member' end, i)
      on conflict do nothing;
      i := i + 1;
    end loop;
    return;
  end if;

  if existing.type = 'channel' and existing.owner_id <> me then
    if me = any(p_members) then
      insert into chat_members(chat_id, user_id, role) values (cid, me, 'follower') on conflict do nothing;
    else
      delete from chat_members where chat_id = cid and user_id = me;
    end if;
    return;
  end if;

  if not exists(select 1 from chat_members where chat_id = cid and user_id = me) then
    raise exception 'NOT_A_MEMBER';
  end if;

  if not (me = any(p_members)) then
    delete from chat_members where chat_id = cid and user_id = me;
    delete from group_cards where chat_id = cid and user_id = me;
    return;
  end if;

  adm := existing.type <> 'group' or private.is_group_admin(cid, me);
  update chats set
    name        = case when adm then coalesce(p->>'name', name) else name end,
    description = case when adm then coalesce(p->>'description', description) else description end,
    avatar_ref  = case when adm then coalesce(p->>'avatar_ref', avatar_ref) else avatar_ref end,
    ephemeral   = coalesce((p->>'ephemeral')::int, ephemeral)
  where id = cid;

  select coalesce(max(ord), 0) + 1 into i from chat_members where chat_id = cid;
  foreach m in array p_members loop
    if not exists(select 1 from chat_members where chat_id = cid and user_id = m) then
      if not adm then raise exception 'NOT_ADMIN'; end if;
      if not exists(select 1 from contacts where owner_id = me and other_id = m) then
        raise exception 'NOT_A_CONTACT %', m;
      end if;
      insert into chat_members(chat_id, user_id, role, ord) values (cid, m, 'member', i);
      i := i + 1;
    end if;
  end loop;
end $$;

-- remove a member and say so in the chat
create or replace function private.group_drop(p_chat text, p_user uuid, p_text text)
returns void language plpgsql security definer set search_path = public as $$
begin
  delete from chat_members where chat_id = p_chat and user_id = p_user;
  delete from group_cards where chat_id = p_chat and user_id = p_user;
  insert into messages(id, chat_id, sender_id, type, body) values ('sys_' || replace(gen_random_uuid()::text, '-', ''), p_chat, null, 'sys', p_text);
end $$;

-- red cards take effect 5 s later (called by any member's app when the 5 s are up, and by a once-a-minute safety job)
create or replace function private.kick_due(p_chat text default null)
returns int language plpgsql security definer set search_path = public as $$
declare r record; n int := 0;
begin
  for r in select g.chat_id, g.user_id, coalesce(p.name, '') nm from group_cards g left join profiles p on p.id = g.user_id
           where g.red and g.red_at <= now() - interval '4.5 seconds' and (p_chat is null or g.chat_id = p_chat)
             and exists(select 1 from chat_members m where m.chat_id = g.chat_id and m.user_id = g.user_id) loop
    perform private.group_drop(r.chat_id, r.user_id, '🟥 تم طرد ' || r.nm || ' من المجموعة بالبطاقة الحمراء');
    n := n + 1;
  end loop;
  return n;
end $$;

create or replace function public.group_admin_action(p_chat text, p_user uuid, p_action text)
returns jsonb language plpgsql security definer set search_path = public as $$
declare
  me uuid := auth.uid();
  c chats%rowtype;
  tgt_role text;
  nm text; my_nm text;
  y smallint; rd boolean;
  kind text; txt text;
begin
  if me is null then raise exception 'NOT_AUTHENTICATED'; end if;
  select * into c from chats where id = p_chat and type = 'group';
  if not found then raise exception 'NOT_A_GROUP'; end if;
  if p_action = 'kick_due' then
    if not private.is_member(p_chat) and not exists(select 1 from group_cards where chat_id = p_chat and user_id = me) then raise exception 'NOT_A_MEMBER'; end if;
    return jsonb_build_object('kicked', private.kick_due(p_chat));
  end if;
  if not private.is_group_admin(p_chat, me) then raise exception 'NOT_ADMIN'; end if;
  select role into tgt_role from chat_members where chat_id = p_chat and user_id = p_user;
  if tgt_role is null then raise exception 'NOT_A_MEMBER'; end if;
  if p_user = me then raise exception 'NOT_ON_SELF'; end if;
  if tgt_role = 'owner' or p_user = c.owner_id then raise exception 'OWNER_PROTECTED'; end if;
  select coalesce(name, '') into nm from profiles where id = p_user;
  select coalesce(name, '') into my_nm from profiles where id = me;

  if p_action = 'make_admin' then
    update chat_members set role = 'admin' where chat_id = p_chat and user_id = p_user;
    insert into messages(id, chat_id, sender_id, type, body) values ('sys_' || replace(gen_random_uuid()::text,'-',''), p_chat, null, 'sys', my_nm || ' عيّن ' || nm || ' مشرفاً للمجموعة');
    return jsonb_build_object('ok', true);
  elsif p_action = 'dismiss_admin' then
    update chat_members set role = 'member' where chat_id = p_chat and user_id = p_user;
    if c.admin_id = p_user then update chats set admin_id = c.owner_id where id = p_chat; end if;
    insert into messages(id, chat_id, sender_id, type, body) values ('sys_' || replace(gen_random_uuid()::text,'-',''), p_chat, null, 'sys', my_nm || ' ألغى إشراف ' || nm);
    return jsonb_build_object('ok', true);
  elsif p_action = 'remove' then
    perform private.group_drop(p_chat, p_user, my_nm || ' أزال ' || nm || ' من المجموعة');
    return jsonb_build_object('ok', true);
  end if;

  -- cards
  select yellow, red into y, rd from group_cards where chat_id = p_chat and user_id = p_user;
  y := coalesce(y, 0); rd := coalesce(rd, false);
  if rd then raise exception 'ALREADY_RED'; end if;
  if p_action = 'yellow' then
    y := y + 1;
    if y >= 3 then rd := true; kind := 'red'; txt := '🟥 بطاقة حمراء لـ ' || nm || ' بعد ثلاث بطاقات صفراء — سيُطرد من المجموعة خلال 5 ثوانٍ';
    else kind := 'yellow'; txt := '🟨 بطاقة صفراء لـ ' || nm || ' (' || y || ' من 3)'; end if;
  elsif p_action = 'unyellow' then
    if y = 0 then raise exception 'NO_CARD'; end if;
    y := y - 1; kind := 'unyellow'; txt := '↩️ ألغى المشرف بطاقة صفراء لـ ' || nm || ' (' || y || ' من 3)';
  elsif p_action = 'red' then
    rd := true; kind := 'red'; txt := '🟥 بطاقة حمراء لـ ' || nm || ' — سيُطرد من المجموعة خلال 5 ثوانٍ';
  else raise exception 'BAD_ACTION'; end if;

  insert into group_cards(chat_id, user_id, yellow, red, red_at, updated_at)
  values (p_chat, p_user, least(y, 3), rd, case when rd then now() end, now())
  on conflict (chat_id, user_id) do update set yellow = excluded.yellow, red = excluded.red, red_at = excluded.red_at, updated_at = now();
  insert into messages(id, chat_id, sender_id, type, body, meta)
  values ('card_' || replace(gen_random_uuid()::text,'-',''), p_chat, me, 'card', txt,
          jsonb_build_object('target', p_user, 'kind', kind, 'n', least(y, 3), 'red', rd));
  return jsonb_build_object('ok', true, 'yellow', least(y, 3), 'red', rd);
end $$;
revoke all on function public.group_admin_action(text, uuid, text) from public, anon;
grant execute on function public.group_admin_action(text, uuid, text) to authenticated;
revoke all on function private.kick_due(text), private.group_drop(text, uuid, text) from public, anon, authenticated;

do $$ begin
  perform cron.unschedule(jobid) from cron.job where jobname = 'buddy_kick_red';
  perform cron.schedule('buddy_kick_red', '* * * * *', 'select private.kick_due()');
exception when others then raise notice 'cron skipped: %', sqlerrm; end $$;

-- ===== 18. last seen can be hidden (no time stored) =====
alter table public.profiles alter column last_seen drop not null;

-- ===== 19. performance: index + RLS evaluated once per statement =====
create index if not exists group_cards_user_idx on public.group_cards(user_id);
drop policy if exists bd_msg_insert on public.messages;
create policy bd_msg_insert on public.messages for insert to authenticated
  with check (private.is_member(chat_id)
              and ((sender_id = (select auth.uid())) or (sender_id is null and type = 'sys'))
              and (not exists(select 1 from chats c where c.id = chat_id and c.type = 'channel')
                   or exists(select 1 from chats c where c.id = chat_id and c.owner_id = (select auth.uid())))
              and not exists(select 1 from group_cards g where g.chat_id = messages.chat_id and g.user_id = (select auth.uid()) and g.red));

-- ===== 20. technical error reports from the app (no message content) =====
create table if not exists public.client_logs (
  id bigserial primary key,
  user_id uuid references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  app_ver text, ua text, kind text not null check (char_length(kind) <= 40), detail jsonb);
create index if not exists client_logs_user_time_idx on public.client_logs(user_id, created_at desc);
alter table public.client_logs enable row level security;
drop policy if exists bd_clog_ins on public.client_logs;
create policy bd_clog_ins on public.client_logs for insert to authenticated with check (user_id = (select auth.uid()));
grant insert on public.client_logs to authenticated;
grant usage, select on sequence public.client_logs_id_seq to authenticated;
do $$ begin execute 'grant all on public.client_logs to service_role'; exception when others then null; end $$;
do $$ begin
  perform cron.unschedule(jobid) from cron.job where jobname = 'buddy_trim_client_logs';
  perform cron.schedule('buddy_trim_client_logs', '17 3 * * *', 'delete from public.client_logs where created_at < now() - interval ''14 days''');
exception when others then raise notice 'cron skipped: %', sqlerrm; end $$;
