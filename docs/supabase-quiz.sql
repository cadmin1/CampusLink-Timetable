-- ======================================================================
-- CampusLink 刷题模块 · 云端表（v12）
--
-- 依赖：先执行 supabase-schema.sql 与 supabase-schema-extended.sql
--
-- 设计约定
--
-- 1. 私有数据表统一复合主键 (user_id, xxx_id)，RLS 只允许本人读写；
-- 2. 公开/分享数据通过 quiz_shares 的分享码按需读取：
--    - quiz_banks / quiz_questions 各有一条「已公开或属于未撤销分享」的只读策略；
--    - 作者撤销分享后，只读策略失效，但对方已导入的副本（新 user_id 的行）
--      仍归对方所有，不受影响；
-- 3. 作答记录是追加型数据：主键 (user_id, answer_id)，合并时只做并集；
-- 4. 错题本保留 updated_at_ms 客户端业务时间，触发器仍维护服务器 updated_at。
-- ======================================================================

-- ----------------------------------------------------------------------
-- 1. 题库
-- ----------------------------------------------------------------------
create table if not exists public.quiz_banks (
    user_id          uuid not null references auth.users (id) on delete cascade,
    bank_id          text not null,
    name             text not null,
    description      text,
    -- PRIVATE / PUBLIC / SHARED_COPY
    visibility       text not null default 'PRIVATE',
    source_share_id  text,
    source_author_id uuid,
    -- 绑定课程名（可选）
    bound_course_name text,
    -- 自动生成题库的来源标识（如 CHAOXING:courseId:HOMEWORK:workId）与来源详情页
    source_key       text,
    source_url       text,
    updated_at       timestamptz not null default now(),
    deleted_at       timestamptz,
    primary key (user_id, bank_id)
);

-- 已有库升级（v14）：题库绑定课程 + 自动生成题库的来源标识
alter table public.quiz_banks add column if not exists bound_course_name text;
alter table public.quiz_banks add column if not exists source_key text;
alter table public.quiz_banks add column if not exists source_url text;

alter table public.quiz_banks enable row level security;

drop policy if exists "quiz_banks own rows" on public.quiz_banks;
create policy "quiz_banks own rows" on public.quiz_banks
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- 公开题库 / 未撤销分享的题库：任何登录用户可读（不能写）。
-- 注意：只有作者主动设为 PUBLIC、或存在未撤销且未过期的分享时可见；
-- SHARED_COPY 是别人导入后的私人副本，**不能**公开可读，否则会泄露每个用户的副本。
drop policy if exists "quiz_banks shared read" on public.quiz_banks;
create policy "quiz_banks shared read" on public.quiz_banks
    for select to authenticated using (
        deleted_at is null
        and (
            visibility = 'PUBLIC'
            or exists (
                select 1 from public.quiz_shares s
                where s.bank_id = quiz_banks.bank_id
                  and s.user_id = quiz_banks.user_id
                  and s.revoked_at is null
                  and s.deleted_at is null
                  and (s.expires_at is null or s.expires_at > (extract(epoch from now()) * 1000)::bigint)
            )
        )
    );

create index if not exists idx_quiz_banks_user_updated
    on public.quiz_banks (user_id, updated_at desc);
create index if not exists idx_quiz_banks_visibility
    on public.quiz_banks (visibility);

-- ----------------------------------------------------------------------
-- 2. 题目
-- ----------------------------------------------------------------------
create table if not exists public.quiz_questions (
    user_id                uuid not null references auth.users (id) on delete cascade,
    question_id            text not null,
    bank_id                text not null,
    type                   text not null,
    stem                   text not null,
    options_json           text,
    answer_json            text not null,
    analysis               text,
    tags_json              text,
    -- JSON 数组：data:image/jpeg;base64,... 题目配图
    images_json            text,
    -- JSON 数组：答案解析配图，判题后才展示
    answer_images_json     text,
    difficulty             smallint not null default 2,
    source                 text not null default 'MANUAL',
    source_hash            text,
    -- 自动生成题目的稳定来源标识（如 CHAOXING:courseId:HOMEWORK:workId:Q:qid）
    source_key             text,
    created_at             bigint not null default 0,
    updated_at             timestamptz not null default now(),
    deleted_at             timestamptz,
    primary key (user_id, question_id)
);

-- 已有库升级（v14）：题目来源标识
alter table public.quiz_questions add column if not exists source_key text;

alter table public.quiz_questions enable row level security;

drop policy if exists "quiz_questions own rows" on public.quiz_questions;
create policy "quiz_questions own rows" on public.quiz_questions
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- 题目：归属的题库对请求者可见（PUBLIC 或未撤销且未过期的分享）时可读
drop policy if exists "quiz_questions shared read" on public.quiz_questions;
create policy "quiz_questions shared read" on public.quiz_questions
    for select to authenticated using (
        deleted_at is null
        and exists (
            select 1 from public.quiz_banks b
            where b.user_id = quiz_questions.user_id
              and b.bank_id = quiz_questions.bank_id
              and b.deleted_at is null
              and (
                  b.visibility = 'PUBLIC'
                  or exists (
                      select 1 from public.quiz_shares s
                      where s.user_id = b.user_id
                        and s.bank_id = b.bank_id
                        and s.revoked_at is null
                        and s.deleted_at is null
                        and (s.expires_at is null or s.expires_at > (extract(epoch from now()) * 1000)::bigint)
                  )
              )
        )
    );

create index if not exists idx_quiz_questions_bank
    on public.quiz_questions (user_id, bank_id);
create index if not exists idx_quiz_questions_user_updated
    on public.quiz_questions (user_id, updated_at desc);
create index if not exists idx_quiz_questions_hash
    on public.quiz_questions (user_id, bank_id, source_hash);

-- ----------------------------------------------------------------------
-- 3. 刷题会话
-- ----------------------------------------------------------------------
create table if not exists public.quiz_sessions (
    user_id        uuid not null references auth.users (id) on delete cascade,
    session_id     text not null,
    bank_id        text not null,
    mode           text not null default 'SEQUENTIAL',
    started_at     bigint not null default 0,
    finished_at    bigint,
    total_count    integer not null default 0,
    correct_count  integer not null default 0,
    wrong_count    integer not null default 0,
    skipped_count  integer not null default 0,
    duration_ms    bigint not null default 0,
    updated_at     timestamptz not null default now(),
    deleted_at     timestamptz,
    primary key (user_id, session_id)
);

alter table public.quiz_sessions enable row level security;

drop policy if exists "quiz_sessions own rows" on public.quiz_sessions;
create policy "quiz_sessions own rows" on public.quiz_sessions
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_quiz_sessions_user_updated
    on public.quiz_sessions (user_id, updated_at desc);
create index if not exists idx_quiz_sessions_started
    on public.quiz_sessions (user_id, started_at desc);

-- ----------------------------------------------------------------------
-- 4. 单题作答明细（追加型）
-- ----------------------------------------------------------------------
create table if not exists public.quiz_answers (
    user_id                  uuid not null references auth.users (id) on delete cascade,
    answer_id                text not null,
    session_id               text not null,
    question_id              text not null,
    question_snapshot_json   text not null,
    user_answer_json         text not null,
    correct_answer_json      text not null,
    result                   text not null,
    self_rating              text,
    asked_at                 bigint not null default 0,
    answered_at              bigint not null default 0,
    duration_ms              bigint not null default 0,
    updated_at               timestamptz not null default now(),
    deleted_at               timestamptz,
    primary key (user_id, answer_id)
);

alter table public.quiz_answers enable row level security;

drop policy if exists "quiz_answers own rows" on public.quiz_answers;
create policy "quiz_answers own rows" on public.quiz_answers
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_quiz_answers_session
    on public.quiz_answers (user_id, session_id);
create index if not exists idx_quiz_answers_question
    on public.quiz_answers (user_id, question_id);
create index if not exists idx_quiz_answers_answered
    on public.quiz_answers (user_id, answered_at desc);

-- ----------------------------------------------------------------------
-- 5. 错题本
-- ----------------------------------------------------------------------
create table if not exists public.quiz_wrong_items (
    user_id         uuid not null references auth.users (id) on delete cascade,
    wrong_id        text not null,
    question_id     text not null,
    bank_id         text not null,
    last_answer_id  text,
    wrong_count     integer not null default 1,
    correct_streak  integer not null default 0,
    mastered        boolean not null default false,
    mastered_at     bigint,
    next_review_at  bigint,
    updated_at_ms   bigint not null default 0,
    updated_at      timestamptz not null default now(),
    deleted_at      timestamptz,
    primary key (user_id, wrong_id)
);

alter table public.quiz_wrong_items enable row level security;

drop policy if exists "quiz_wrong_items own rows" on public.quiz_wrong_items;
create policy "quiz_wrong_items own rows" on public.quiz_wrong_items
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_quiz_wrong_user_updated
    on public.quiz_wrong_items (user_id, updated_at desc);
create index if not exists idx_quiz_wrong_question
    on public.quiz_wrong_items (user_id, question_id);

-- ----------------------------------------------------------------------
-- 6. 收藏
-- ----------------------------------------------------------------------
create table if not exists public.quiz_favorites (
    user_id      uuid not null references auth.users (id) on delete cascade,
    favorite_id  text not null,
    question_id  text not null,
    created_at   bigint not null default 0,
    updated_at   timestamptz not null default now(),
    deleted_at   timestamptz,
    primary key (user_id, favorite_id)
);

alter table public.quiz_favorites enable row level security;

drop policy if exists "quiz_favorites own rows" on public.quiz_favorites;
create policy "quiz_favorites own rows" on public.quiz_favorites
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

create index if not exists idx_quiz_favorites_user
    on public.quiz_favorites (user_id, updated_at desc);
create index if not exists idx_quiz_favorites_question
    on public.quiz_favorites (user_id, question_id);

-- ----------------------------------------------------------------------
-- 7. 分享（分享码 / 公开题库）
-- ----------------------------------------------------------------------
create table if not exists public.quiz_shares (
    user_id      uuid not null references auth.users (id) on delete cascade,
    share_id     text not null,
    bank_id      text not null,
    share_code   text not null,
    visibility   text not null default 'PUBLIC',
    expires_at   bigint,
    revoked_at   timestamptz,
    created_at   bigint not null default 0,
    updated_at   timestamptz not null default now(),
    deleted_at   timestamptz,
    primary key (user_id, share_id)
);

-- 说明：share_code 是随机 8 位码，不是密钥级秘密；按码查询只能拿到该分享对应的题库。
-- 若需要严格「按码查找、不可枚举」，可把下表的 select 换成 security definer 函数：
--   create or replace function public.find_quiz_share(p_code text)
--   returns setof public.quiz_shares language sql security definer
--   set search_path = public as $$
--     select * from public.quiz_shares
--     where share_code = p_code and revoked_at is null and deleted_at is null
--       and (expires_at is null or expires_at > (extract(epoch from now()) * 1000)::bigint);
--   $$;
-- 客户端调用 /rest/v1/rpc/find_quiz_share?p_code=XXXX 即可。

alter table public.quiz_shares enable row level security;

-- 作者本人全权限（授权后可通过分享码读取其题库）
drop policy if exists "quiz_shares own rows" on public.quiz_shares;
create policy "quiz_shares own rows" on public.quiz_shares
    for all using (user_id = auth.uid()) with check (user_id = auth.uid());

-- 未撤销的分享只允许登录用户按 share_code 精确查询（不暴露全表枚举）
drop policy if exists "quiz_shares public read" on public.quiz_shares;
create policy "quiz_shares public read" on public.quiz_shares
    for select to authenticated using (
        revoked_at is null
        and deleted_at is null
        and (expires_at is null or expires_at > (extract(epoch from now()) * 1000)::bigint)
    );

create unique index if not exists idx_quiz_shares_code on public.quiz_shares (share_code);
create index if not exists idx_quiz_shares_bank
    on public.quiz_shares (user_id, bank_id);
create index if not exists idx_quiz_shares_user_updated
    on public.quiz_shares (user_id, updated_at desc);

-- ----------------------------------------------------------------------
-- 8. updated_at 统一用服务器时间
-- ----------------------------------------------------------------------
do $$
declare t text;
begin
    foreach t in array array[
        'quiz_banks', 'quiz_questions', 'quiz_sessions',
        'quiz_answers', 'quiz_wrong_items', 'quiz_favorites', 'quiz_shares'
    ]
    loop
        execute format('drop trigger if exists trg_touch_updated_at on public.%I', t);
        execute format(
            'create trigger trg_touch_updated_at before insert or update on public.%I
             for each row execute function public.touch_updated_at()', t);
    end loop;
end $$;

-- ======================================================================
-- 自检：应该看到 7 张表 + 策略
--   select tablename, policyname from pg_policies
--   where tablename like 'quiz_%';
-- ======================================================================
