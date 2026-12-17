-- ======================================================================
-- CampusLink 云同步 · 扩展表（学期 / 作息 / 调课 / 待办 / 昵称）
--
-- 依赖：先执行 supabase-schema.sql（timetable_entries + RLS 基础）
--
-- 设计约定
--
-- 1. **复合主键 (user_id, xxx_id)**
--    课程条目用 UUID 所以全局唯一，但 term_id 之类的 id 是可读的
--    （"TRM-2026F"），两个用户很可能撞上。单列主键会让 A 的学期
--    覆盖 B 的 —— 复合主键 + RLS 双重保险。
--
-- 2. **统一 updated_at / deleted_at**
--    updated_at 用**服务器时间**（触发器强制 now()），不用客户端时钟 ——
--    设备时间差几分钟就会让多设备的"谁先改"判断错乱。
--    deleted_at 是墓碑，pull 时据此在本地软删。
--
-- 3. **每张表独立 RLS**
--    和 timetable_entries 同样的 `user_id = auth.uid()` 策略。
-- ======================================================================

-- ----------------------------------------------------------------------
-- 1. 学期（含开学日 —— 换设备后不知道第几周，整张表都会算错）
-- ----------------------------------------------------------------------
create table if not exists public.terms (
    user_id      uuid not null references auth.users (id) on delete cascade,
    term_id      text not null,
    name         text not null,
    -- 开学日，ISO yyyy-MM-dd。第 1 周 = 包含该日的自然周
    start_date   text,
    is_current   boolean not null default false,
    sort_key     bigint not null default 0,
    updated_at   timestamptz not null default now(),
    deleted_at   timestamptz,
    primary key (user_id, term_id)
);

alter table public.terms enable row level security;
drop policy if exists "own rows only" on public.terms;
create policy "own rows only" on public.terms
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_terms_user_updated
    on public.terms (user_id, updated_at desc);

-- ----------------------------------------------------------------------
-- 2. 自建作息表（节次时间）
--    换了设备作息丢了，提醒时间会整体错位。
--    periods_raw 沿用本地的 `1|8:25|9:05;2|9:10|9:50` 紧凑格式，
--    人眼可读、可直接改，不需要 JSON。
-- ----------------------------------------------------------------------
create table if not exists public.period_schedules (
    user_id      uuid not null references auth.users (id) on delete cascade,
    schedule_id  text not null,
    name         text not null,
    periods_raw  text not null,
    author_name  text,
    -- LOCAL = 自己建的；SHARED = 从别人那同步来的
    source       text not null default 'LOCAL',
    updated_at   timestamptz not null default now(),
    deleted_at   timestamptz,
    primary key (user_id, schedule_id)
);

alter table public.period_schedules enable row level security;
drop policy if exists "own rows only" on public.period_schedules;
create policy "own rows only" on public.period_schedules
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_schedules_user_updated
    on public.period_schedules (user_id, updated_at desc);

-- ----------------------------------------------------------------------
-- 3. 调课 / 停课
--    只影响"某一天的那一次课"，和改整门课是两回事。
-- ----------------------------------------------------------------------
create table if not exists public.timetable_overrides (
    user_id          uuid not null references auth.users (id) on delete cascade,
    override_id      text not null,
    entry_id         text not null,
    date             text not null,
    cancelled        boolean not null default false,
    day_of_week      smallint,
    period_start     smallint,
    period_end       smallint,
    classroom_raw    text,
    note             text,
    updated_at       timestamptz not null default now(),
    deleted_at       timestamptz,
    primary key (user_id, override_id)
);

alter table public.timetable_overrides enable row level security;
drop policy if exists "own rows only" on public.timetable_overrides;
create policy "own rows only" on public.timetable_overrides
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_overrides_user_updated
    on public.timetable_overrides (user_id, updated_at desc);
create index if not exists idx_overrides_entry
    on public.timetable_overrides (user_id, entry_id);

-- ----------------------------------------------------------------------
-- 4. 待办
--    课表回答"我什么时候有课"，待办回答"我这周还要做什么"。
--    换设备后待办没了，等于白记。
-- ----------------------------------------------------------------------
create table if not exists public.todos (
    user_id         uuid not null references auth.users (id) on delete cascade,
    todo_id         text not null,
    title           text not null,
    detail          text,
    due_date        text,
    due_time        text,
    priority        smallint not null default 0,
    done            boolean not null default false,
    done_at         bigint,
    course_name     text,
    remind_minutes  integer,
    term_id         text,
    updated_at      timestamptz not null default now(),
    deleted_at      timestamptz,
    primary key (user_id, todo_id)
);

alter table public.todos enable row level security;
drop policy if exists "own rows only" on public.todos;
create policy "own rows only" on public.todos
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_todos_user_updated
    on public.todos (user_id, updated_at desc);
create index if not exists idx_todos_due
    on public.todos (user_id, due_date);

-- ----------------------------------------------------------------------
-- 5. 用户资料（昵称）
--
--    单独一张表而不是塞进 auth.users —— 后者是 Supabase 管的，
--    改它的 metadata 要走 Admin API，客户端做不了。
--
--    昵称只是**自己认账的标签**：换设备登录后要认得出"这是我那个号"。
--    所以不涉及"给谁看"，纯粹是个人偏好。
-- ----------------------------------------------------------------------
create table if not exists public.user_profiles (
    user_id     uuid primary key references auth.users (id) on delete cascade,
    nickname    text,
    updated_at  timestamptz not null default now()
);

alter table public.user_profiles enable row level security;
drop policy if exists "own rows only" on public.user_profiles;
create policy "own rows only" on public.user_profiles
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- ----------------------------------------------------------------------
-- 6. updated_at 统一用服务器时间
--
--    **不用客户端时钟**：设备时间差几分钟，多设备的"谁改得晚"就判断错了。
--    客户端传的 updated_at 一律忽略，直接用 now()。
--    原来的 touch_updated_at 是"没传才用 now()"，这里改成无条件覆盖 ——
--    扩展表是全新建的，正好按正确语义来。
-- ----------------------------------------------------------------------
create or replace function public.touch_updated_at()
returns trigger
language plpgsql
as $$
begin
    new.updated_at := now();
    return new;
end;
$$;

do $$
declare t text;
begin
    foreach t in array array['terms', 'period_schedules', 'timetable_overrides', 'todos']
    loop
        execute format('drop trigger if exists trg_touch_updated_at on public.%I', t);
        execute format(
            'create trigger trg_touch_updated_at before insert or update on public.%I
             for each row execute function public.touch_updated_at()', t);
    end loop;
end $$;

-- 旧的 timetable_entries 也统一成服务器时间（原来是"没传才用 now"）
drop trigger if exists trg_touch_updated_at on public.timetable_entries;
create trigger trg_touch_updated_at
    before insert or update on public.timetable_entries
    for each row
    execute function public.touch_updated_at();

-- ======================================================================
-- 自检：应该看到 6 张表 + 6 条策略
--   select tablename, policyname from pg_policies
--   where tablename in ('timetable_entries','terms','period_schedules',
--                        'timetable_overrides','todos','user_profiles');
-- ======================================================================
