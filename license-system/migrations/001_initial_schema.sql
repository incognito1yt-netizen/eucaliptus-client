-- License verification system schema for Eucaliptus Client
-- Run this in Supabase SQL editor.

-- Enable UUID extension if not already present
create extension if not exists "uuid-ossp";

-- Licenses table
create table if not exists public.licenses (
    id          uuid primary key default uuid_generate_v4(),
    license_key text not null unique,
    hwid        text,
    email       text,
    created_at  timestamptz not null default now(),
    expires_at  timestamptz,
    revoked     boolean not null default false,
    product     text not null default 'eucaliptus_cactus_builder'
);

-- Index for fast lookup by license_key
create index if not exists idx_licenses_key on public.licenses (license_key);

-- Index for finding expired-but-not-revoked keys (cleanup job)
create index if not exists idx_licenses_expires on public.licenses (expires_at)
    where revoked = false;

-- Audit log table
create table if not exists public.audit_log (
    id          bigserial primary key,
    ip          text,
    hwid        text,
    license_key text,
    success     boolean not null,
    reason      text,
    created_at  timestamptz not null default now()
);

-- Index for recent failures (fraud detection)
create index if not exists idx_audit_created on public.audit_log (created_at desc);
create index if not exists idx_audit_key on public.audit_log (license_key, created_at desc);

-- Admin tokens table (for the admin endpoint secret rotation)
create table if not exists public.admin_tokens (
    id          uuid primary key default uuid_generate_v4(),
    token_hash  text not null,
    name        text,
    created_at  timestamptz not null default now(),
    expires_at  timestamptz
);

-- Webhook secrets table (for store webhook verification)
create table if not exists public.webhook_secrets (
    id          uuid primary key default uuid_generate_v4(),
    provider    text not null, -- 'gumroad' | 'lemon_squeezy'
    secret_hash text not null,
    created_at  timestamptz not null default now()
);

-- Enable RLS (row level security) — service role bypasses, so we keep
-- the tables readable only by the service role key.
alter table public.licenses enable row level security;
alter table public.audit_log enable row level security;
alter table public.admin_tokens enable row level security;
alter table public.webhook_secrets enable row level security;

-- Allow service role full access (the Worker uses SERVICE_ROLE_KEY).
-- No anon/auth policies are needed since the Worker never authenticates as a user.
create policy "service_all_licenses" on public.licenses
    for all to service_role
    using (true)
    with check (true);

create policy "service_all_audit" on public.audit_log
    for all to service_role
    using (true)
    with check (true);

create policy "service_all_admin_tokens" on public.admin_tokens
    for all to service_role
    using (true)
    with check (true);

create policy "service_all_webhook_secrets" on public.webhook_secrets
    for all to service_role
    using (true)
    with check (true);

-- Helper function: atomically bind HWID on first use.
-- Returns 'ok' | 'already_bound' | 'mismatch' | 'revoked' | 'expired' | 'not_found'.
create or replace function bind_hwid(
    p_license_key text,
    p_hwid text
)
returns text
language plpgsql
as $$
declare
    v_hwid text;
    v_revoked boolean;
    v_expires timestamptz;
begin
    select hwid, revoked, expires_at
        into v_hwid, v_revoked, v_expires
    from public.licenses
    where license_key = p_license_key;

    if not found then
        return 'not_found';
    end if;

    if v_revoked then
        return 'revoked';
    end if;

    if v_expires is not null and v_expires < now() then
        return 'expired';
    end if;

    if v_hwid is null then
        -- First use: bind this HWID.
        update public.licenses
           set hwid = p_hwid
         where license_key = p_license_key;
        return 'ok';
    end if;

    if v_hwid = p_hwid then
        return 'ok';
    end if;

    return 'mismatch';
end;
$$;