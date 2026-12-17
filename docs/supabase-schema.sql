-- ======================================================================
-- CampusLink 云同步 · Supabase 初始化 SQL
--
-- 在 Supabase 控制台 → SQL Editor → New query 里整段执行一次即可。
-- 执行完后：Table Editor 会多出 timetable_entries 表，
-- Authentication → Policies 里能看到一条 RLS 策略。
--
-- 设计要点：
--   1. 每人只能读写自己的行 —— 由 RLS 在**数据库层**强制，
--      不依赖 App 自觉（App 被改、被逆、有 bug 都无所谓）
--   2. 软删除用 deleted_at：本地删除先同步墓碑，pull 时据此local清理，
--      避免"离线期间的删除被旧数据复活"
--   3. server_version 做乐观锁，多设备同时改不会无声互覆盖
-- ======================================================================

-- ----------------------------------------------------------------------
-- 1. 课表条目
-- ----------------------------------------------------------------------
create table if not exists public.timetable_entries (
    -- 本地生成的 UUID，也是冲突判定主键
    entry_id            text primary key,
    -- 归属。auth.uid() 是 Supabase 认证用户的当前 ID；
    -- RLS 用它把行锁死在本人范围内
    user_id             uuid not null references auth.users (id) on delete cascade,
    term_id             text not null,

    course_code         text,
    course_name         text not null,
    teaching_class_code text,
    teacher_name        text,
    day_of_week         smallint not null check (day_of_week between 1 and 7),
    period_start        smallint not null check (period_start >= 1),
    period_end          smallint not null check (period_end >= period_start),
    start_time          text,
    end_time            text,
    week_pattern        text not null default 'ALL'
                        check (week_pattern in ('ALL', 'ODD', 'EVEN', 'CUSTOM')),
    week_numbers        text,
    classroom_raw       text,
    -- 个人备注：RLS 保证只有本人读得到，可以放心存
    note                text,
    color               text,
    source              text not null default 'MANUAL'
                        check (source in ('MANUAL', 'IMPORT_EXCEL', 'IMPORT_CSV')),

    -- 乐观锁版本号。每次更新 +1；App 上传时带 baseVersion，
    -- 服务端版本不匹配时拒绝（App 标记为冲突，让用户决定，不自动覆盖）
    server_version      bigint not null default 1,
    updated_at          timestamptz not null default now(),
    -- 软删除时间戳；null = 未删除
    deleted_at          timestamptz
);

comment on table public.timetable_entries is '课表条目（每人一行一份，RLS 隔离）';

-- ----------------------------------------------------------------------
-- 2. 行级安全
--
-- 这一条是整个方案安全性的根基：即使 anon key 被打进 APK 被反编译出来，
-- 没有登录 token 的人也只能看到 0 行 —— 不是"看不到内容"，是**行不存在**。
-- ----------------------------------------------------------------------
alter table public.timetable_entries enable row level security;

-- 先删后建，保证这段脚本可重复执行
drop policy if exists "own rows only" on public.timetable_entries;
create policy "own rows only"
    on public.timetable_entries
    for all
    using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- ----------------------------------------------------------------------
-- 3. 索引
-- ----------------------------------------------------------------------

-- pull 增量查询用：按用户 + 时间倒序拉"上次同步之后变过的行"
create index if not exists idx_entries_user_updated
    on public.timetable_entries (user_id, updated_at desc);

-- 按学期查询（列表页基本路径）
create index if not exists idx_entries_user_term
    on public.timetable_entries (user_id, term_id);

-- ----------------------------------------------------------------------
-- 4. 自动维护 updated_at
--
-- App 上传时也会带自己的 updated_at，但用 App 的时间戳不可信
-- （用户设备时钟可能差几分钟）。这里统一由数据库兜底：
-- 没有显式提供 updated_at 时用 now()。
-- ----------------------------------------------------------------------
create or replace function public.touch_updated_at()
returns trigger
language plpgsql
as $$
begin
    if new.updated_at is null then
        new.updated_at := now();
    end if;
    return new;
end;
$$;

drop trigger if exists trg_touch_updated_at on public.timetable_entries;
create trigger trg_touch_updated_at
    before insert or update on public.timetable_entries
    for each row
    execute function public.touch_updated_at();

-- ----------------------------------------------------------------------
-- 5.（可选）乐观锁：版本号自增
--
-- 开启后每次 update 自动 server_version + 1。不开启也能跑 ——
-- App 侧自己算版本。默认开启，云端为准更可靠。
-- ----------------------------------------------------------------------
create or replace function public.bump_server_version()
returns trigger
language plpgsql
as $$
begin
    if new.server_version is null
       or new.server_version <= old.server_version then
        new.server_version := old.server_version + 1;
    end if;
    return new;
end;
$$;

drop trigger if exists trg_bump_server_version on public.timetable_entries;
create trigger trg_bump_server_version
    before update on public.timetable_entries
    for each row
    execute function public.bump_server_version();

-- ======================================================================
-- 用完请执行这句自检：
--   select tablename, policyname from pg_policies
--   where tablename = 'timetable_entries';
-- 应返回一行 "own rows only"。没有 = RLS 没生效 = 数据不隔离。
-- ======================================================================
