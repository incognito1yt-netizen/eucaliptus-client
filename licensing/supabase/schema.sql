-- ============================================================================
-- Eucaliptus Client - license database schema (Supabase / Postgres 15+)
--
-- Apply from the Supabase SQL editor (or `psql -f schema.sql` against the
-- project database). Everything the Worker needs is here; the Worker talks to
-- the database through the Supabase REST API with the SERVICE ROLE key, which
-- bypasses row level security. RLS is still enabled so no anon key can read
-- licenses.
-- ============================================================================

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------------
-- licenses
-- ---------------------------------------------------------------------------
create table if not exists public.licenses (
    id          uuid primary key default gen_random_uuid(),
    license_key text not null unique,
    hwid        text,                          -- null = not bound yet (first run claims it)
    email       text,
    plan        text not null default 'standard',
    notes       text,
    created_at  timestamptz not null default now(),
    expires_at  timestamptz,                   -- null = never expires
    revoked     boolean not null default false,
    revoked_at  timestamptz,
    last_seen_at timestamptz,                  -- last successful verify
    last_hwid   text,                          -- hwid used on the last successful verify
    device_pub  text,                          -- base64url SPKI of the install's device key
    metadata    jsonb not null default '{}'::jsonb
);

-- Idempotent migration for databases created before device keys existed.
alter table public.licenses add column if not exists device_pub text;

comment on table public.licenses is 'One row per sold license key. hwid + device_pub are claimed on first verify.';
comment on column public.licenses.license_key is 'Secret the customer types into the mod. Treat like a password.';
comment on column public.licenses.hwid is 'SHA-256 hex of the machine fingerprint. Null until first successful verify.';
comment on column public.licenses.device_pub is 'P-256 public key (SPKI, base64url) the install proves possession of on every /verify. Null until first verify.';

create index if not exists licenses_device_pub_idx on public.licenses (device_pub);

create index if not exists licenses_hwid_idx on public.licenses (hwid);
create index if not exists licenses_email_idx on public.licenses (email);

-- ---------------------------------------------------------------------------
-- audit_log
-- ---------------------------------------------------------------------------
create table if not exists public.audit_log (
    id          bigint generated always as identity primary key,
    license_key text,
    hwid        text,
    ip          text,
    user_agent  text,
    endpoint    text not null default 'verify',
    ok          boolean not null,
    reason      text,
    created_at  timestamptz not null default now()
);

comment on table public.audit_log is 'Every verify attempt, pass or fail. Feed it to a dashboard to spot key sharing.';

create index if not exists audit_log_key_idx on public.audit_log (license_key, created_at desc);
create index if not exists audit_log_hwid_idx on public.audit_log (hwid, created_at desc);
create index if not exists audit_log_created_idx on public.audit_log (created_at desc);

-- Keep the table bounded: anything older than 13 months is noise. Run manually
-- or from a pg_cron job:
--   delete from public.audit_log where created_at < now() - interval '13 months';
--
-- (No partial index on that predicate: Postgres rejects it because now() is
-- STABLE and index predicates require IMMUTABLE functions.)
-- ---------------------------------------------------------------------------
-- Row level security
-- ---------------------------------------------------------------------------
-- The Worker authenticates with the service role key, which bypasses RLS.
-- The anon / authenticated keys (even if leaked) can do nothing here.
alter table public.licenses enable row level security;
alter table public.audit_log enable row level security;

-- Deliberately NO policies for anon/authenticated: with RLS enabled and zero
-- policies, both roles are denied. Only the service role gets through.

-- ---------------------------------------------------------------------------
-- Helper: revoke a key (used by the admin endpoint / SQL editor)
-- ---------------------------------------------------------------------------
create or replace function public.revoke_license(p_key text)
returns public.licenses
language plpgsql
security definer
set search_path = public
as $$
declare
    affected public.licenses;
begin
    update public.licenses
       set revoked = true,
           revoked_at = now()
     where license_key = p_key
     returning * into affected;

    if affected is null then
        raise exception 'license key % not found', p_key;
    end if;

    return affected;
end;
$$;

-- ---------------------------------------------------------------------------
-- Optional: scrub old audit rows. Run manually or from a pg_cron job:
--   delete from public.audit_log where created_at < now() - interval '13 months';
-- ---------------------------------------------------------------------------
