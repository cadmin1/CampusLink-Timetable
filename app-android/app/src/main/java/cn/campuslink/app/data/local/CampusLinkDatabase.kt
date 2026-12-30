package cn.campuslink.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 → v2 迁移。
 *
 * SQL 集中放在这里而不是匿名写在 `Migration` 对象里，是为了让 **JVM 单元测试
 * 也能执行同一份 SQL**（用 sqlite-jdbc 建旧库、跑迁移、验证数据不丢）。
 * 否则"用户升级后课表还在不在"这件事只能靠真机手测。
 */
internal object MigrationV1V2 {
    /** v1 → v2 的全部语句，按顺序执行 */
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `local_term` (
            `termId` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `startDate` TEXT,
            `isCurrent` INTEGER NOT NULL,
            `sortKey` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL,
            PRIMARY KEY(`termId`)
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `local_override` (
            `overrideId` TEXT NOT NULL,
            `entryId` TEXT NOT NULL,
            `date` TEXT NOT NULL,
            `cancelled` INTEGER NOT NULL,
            `dayOfWeek` INTEGER,
            `periodStart` INTEGER,
            `periodEnd` INTEGER,
            `classroomRaw` TEXT,
            `note` TEXT,
            `createdAt` INTEGER NOT NULL,
            PRIMARY KEY(`overrideId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_local_override_entryId` " +
            "ON `local_override` (`entryId`)",
        "CREATE INDEX IF NOT EXISTS `index_local_override_date` " +
            "ON `local_override` (`date`)",
        // 老数据里已有课程用的 termId 必须有对应的学期记录，否则学期下拉里
        // 会空着，用户看到课表却不知道它属于哪个学期。
        """
        INSERT OR IGNORE INTO `local_term`
            (`termId`, `name`, `startDate`, `isCurrent`, `sortKey`, `createdAt`)
        SELECT DISTINCT termId, termId, NULL, 0, 0, 0
        FROM `local_entry`
        WHERE termId IS NOT NULL AND termId != ''
        """.trimIndent(),
    )
}

/** v2 → v3 的语句。与 [MigrationV1V2] 同样集中放置，便于测试直接执行。 */
internal object MigrationV2V3 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `local_schedule` (
            `scheduleId` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `periodsRaw` TEXT NOT NULL,
            `authorName` TEXT,
            `remoteId` TEXT,
            `source` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`scheduleId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_local_schedule_remoteId` " +
            "ON `local_schedule` (`remoteId`)",
    )
}

/** v3 → v4 的语句。与前面两个迁移同样集中放置，便于测试直接执行。 */
/**
 * v4 → v5：移除预览缓存表（已无任何读写方）。
 *
 * 显式 DROP 而不是留着 —— 留一张没人读写的表只会让后来的人以为还有用。
 * 用户的课表、待办、学期等数据不受影响。
 */
/**
 * v5 → v6：给学期 / 调课 / 作息 / 待办加 syncState 列。
 *
 * 课表条目早就有这一列，这四张表没有 —— 结果是它们无法判断
 * "本地这行是不是还没上传"，拉云端时就没法保护用户的离线编辑。
 * 统一之后，同步逻辑对所有表用同一套规则。
 */
/**
 * v6 → v7：学习中心（学习通作业/考试缓存 + 学习计划 + 倒计时 + 对话）。
 *
 * 纯新增表，不动任何已有数据。种子数据（考研/国考倒计时）一并插入 ——
 * 这两条是官方公告的确定日期，用户首次打开就能看到，不需要先配置。
 */
internal object MigrationV6V7 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `chaoxing_course` (
            `courseId` TEXT NOT NULL,
            `classId` TEXT NOT NULL,
            `cpi` TEXT,
            `enc` TEXT,
            `title` TEXT NOT NULL,
            `teacher` TEXT,
            `courseUrl` TEXT,
            `fetchedAt` INTEGER NOT NULL,
            PRIMARY KEY(`courseId`)
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS `chaoxing_task` (
            `taskId` TEXT NOT NULL,
            `courseId` TEXT NOT NULL,
            `courseName` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `statusRaw` TEXT NOT NULL,
            `pending` INTEGER NOT NULL,
            `deadline` TEXT,
            `deadlineRaw` TEXT,
            `detailUrl` TEXT,
            `fetchedAt` INTEGER NOT NULL,
            PRIMARY KEY(`taskId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_chaoxing_task_pending_deadline` " +
            "ON `chaoxing_task` (`pending`, `deadline`)",
        "CREATE INDEX IF NOT EXISTS `index_chaoxing_task_courseId` " +
            "ON `chaoxing_task` (`courseId`)",

        """
        CREATE TABLE IF NOT EXISTS `study_plan` (
            `id` TEXT NOT NULL,
            `goalJson` TEXT NOT NULL,
            `planJson` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS `study_countdown` (
            `id` TEXT NOT NULL,
            `label` TEXT NOT NULL,
            `examAt` TEXT NOT NULL,
            `note` TEXT,
            `sortOrder` INTEGER NOT NULL,
            `custom` INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(`id`)
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS `study_chat` (
            `msgId` TEXT NOT NULL,
            `role` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            PRIMARY KEY(`msgId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_study_chat_createdAt` ON `study_chat` (`createdAt`)",

        // 种子：2027 考研初试与国考笔试（官方公告日期）。
        // 用 INSERT OR IGNORE：迁移只会跑一次，但万一用户删过再回滚也不报错。
        "INSERT OR IGNORE INTO `study_countdown` (`id`,`label`,`examAt`,`note`,`sortOrder`,`custom`) " +
            "VALUES ('KAOYAN','考研初试','2026-12-19T08:30','2027 年全国硕士研究生招生考试初试',1,0)",
        "INSERT OR IGNORE INTO `study_countdown` (`id`,`label`,`examAt`,`note`,`sortOrder`,`custom`) " +
            "VALUES ('KAOGONG','国考笔试','2026-11-29T09:00','2027 年度国考公共科目（行测 9:00 / 申论 14:00）',2,0)",
    )
}

/**
 * v7 → v8：移除 AI 学习规划相关的两张表。
 *
 * 去掉 AI 规划后，`study_plan`（AI 产出的周计划）和 `study_chat`（对话历史）
 * 都没有读写方了。留一张没人读写的表，只会让后来的人以为还有用 ——
 * 这正是 v4 → v5 删掉预览缓存表的同一个理由。
 *
 * **不动** `study_countdown`：考研/国考倒计时是独立于 AI 的一眼可见信息，
 * 它在待办页照常显示，跟"AI 怎么排计划"没关系。
 *
 * 课表、待办、学习通作业这些用户数据一律不碰。
 */
internal object MigrationV7V8 {
    val STATEMENTS: List<String> = listOf(
        "DROP TABLE IF EXISTS `study_plan`",
        "DROP TABLE IF EXISTS `study_chat`",
    )
}

/**
 * v8 → v9：倒计时从"考试倒计时"改成"作业倒计时 + 用户自定义"。
 *
 * 预置的考研初试、国考笔试两条被删掉 —— 用户要的是"即将过期的作业还剩多久"，
 * 而不是两个跟他今天没什么关系的远期考试日期。
 *
 * 删的是**种子数据**，不是用户自己的东西：只删 `custom = 0`（没被用户改过）的。
 * 用户手动改过日期的那条留着 —— 那是他的数据。
 *
 * 表本身保留：它现在装用户自定义的倒计时（"毕业答辩""体测报名"这类）。
 */
internal object MigrationV8V9 {
    val STATEMENTS: List<String> = listOf(
        "DELETE FROM `study_countdown` WHERE `custom` = 0 AND `id` IN ('KAOYAN','KAOGONG')",
    )
}

/**
 * v9 → v10：新增"学习通章节任务点进度"表。
 *
 * 纯新增，不动任何既有表 —— 用户的课表、待办、作业记录一条都不受影响。
 * 新表在下次刷新学习通时自动填上。
 */
internal object MigrationV9V10 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `chaoxing_chapter` (
            `chapterId` TEXT NOT NULL,
            `courseId` TEXT NOT NULL,
            `courseName` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `order` INTEGER NOT NULL,
            `doneCount` INTEGER NOT NULL,
            `totalCount` INTEGER NOT NULL,
            `remaining` INTEGER NOT NULL,
            `fetchedAt` INTEGER NOT NULL,
            PRIMARY KEY(`chapterId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_chaoxing_chapter_courseId` ON `chaoxing_chapter` (`courseId`)",
        "CREATE INDEX IF NOT EXISTS `index_chaoxing_chapter_remaining` ON `chaoxing_chapter` (`remaining`)",
    )
}

/**
 * v10 → v11：作业表加一列"得分"。
 *
 * 学习通只在「我的作业」表格视图里给分数，而且只对已批阅的有值，
 * 所以这一列可空 —— 待做的作业就是 NULL，不是 0（0 分和"没批"是两回事）。
 */
internal object MigrationV10V11 {
    val STATEMENTS: List<String> = listOf(
        "ALTER TABLE `chaoxing_task` ADD COLUMN `score` INTEGER",
    )
}

internal object MigrationV5V6 {
    val STATEMENTS = listOf(
        "ALTER TABLE `local_term` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
        "ALTER TABLE `local_override` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
        "ALTER TABLE `local_schedule` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
        "ALTER TABLE `local_todo` ADD COLUMN `syncState` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'",
    )
}

internal object MigrationV4V5 {
    val STATEMENTS = listOf(
        "DROP TABLE IF EXISTS `cached_preview_message`",
    )
}

internal object MigrationV3V4 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `local_todo` (
            `todoId` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `detail` TEXT,
            `dueDate` TEXT,
            `dueTime` TEXT,
            `priority` INTEGER NOT NULL,
            `done` INTEGER NOT NULL,
            `doneAt` INTEGER,
            `courseName` TEXT,
            `remindMinutes` INTEGER,
            `termId` TEXT,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`todoId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_local_todo_dueDate` ON `local_todo` (`dueDate`)",
        "CREATE INDEX IF NOT EXISTS `index_local_todo_done` ON `local_todo` (`done`)",
    )
}

/**
 * v11 → v12：新增刷题模块（题库、题目、刷题记录、错题本、收藏、导入批次、分享）。
 *
 * 纯新增表，不动任何已有数据 —— 课表、待办、学习通缓存一条都不受影响。
 * 这些表都带 ownerUserId，同一设备切换账号时按账号隔离。
 */
internal object MigrationV11V12 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `quiz_bank` (
            `bankId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `name` TEXT NOT NULL,
            `description` TEXT,
            `visibility` TEXT NOT NULL,
            `sourceShareId` TEXT,
            `sourceAuthorId` TEXT,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`bankId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_bank_ownerUserId` ON `quiz_bank` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_bank_syncState` ON `quiz_bank` (`syncState`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_bank_visibility` ON `quiz_bank` (`visibility`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_question` (
            `questionId` TEXT NOT NULL,
            `bankId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `type` TEXT NOT NULL,
            `stem` TEXT NOT NULL,
            `optionsJson` TEXT,
            `answerJson` TEXT NOT NULL,
            `analysis` TEXT,
            `tagsJson` TEXT,
            `difficulty` INTEGER NOT NULL,
            `source` TEXT NOT NULL,
            `sourceHash` TEXT,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`questionId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_question_bankId` ON `quiz_question` (`bankId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_question_ownerUserId` ON `quiz_question` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_question_syncState` ON `quiz_question` (`syncState`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_question_sourceHash` ON `quiz_question` (`sourceHash`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_session` (
            `sessionId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `bankId` TEXT NOT NULL,
            `mode` TEXT NOT NULL,
            `startedAt` INTEGER NOT NULL,
            `finishedAt` INTEGER,
            `totalCount` INTEGER NOT NULL,
            `correctCount` INTEGER NOT NULL,
            `wrongCount` INTEGER NOT NULL,
            `skippedCount` INTEGER NOT NULL,
            `durationMs` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`sessionId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_session_ownerUserId` ON `quiz_session` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_session_bankId` ON `quiz_session` (`bankId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_session_syncState` ON `quiz_session` (`syncState`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_session_startedAt` ON `quiz_session` (`startedAt`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_answer` (
            `answerId` TEXT NOT NULL,
            `sessionId` TEXT NOT NULL,
            `questionId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `questionSnapshotJson` TEXT NOT NULL,
            `userAnswerJson` TEXT NOT NULL,
            `correctAnswerJson` TEXT NOT NULL,
            `result` TEXT NOT NULL,
            `selfRating` TEXT,
            `askedAt` INTEGER NOT NULL,
            `answeredAt` INTEGER NOT NULL,
            `durationMs` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`answerId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_answer_sessionId` ON `quiz_answer` (`sessionId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_answer_questionId` ON `quiz_answer` (`questionId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_answer_ownerUserId` ON `quiz_answer` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_answer_answeredAt` ON `quiz_answer` (`answeredAt`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_answer_syncState` ON `quiz_answer` (`syncState`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_wrong_item` (
            `wrongId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `questionId` TEXT NOT NULL,
            `bankId` TEXT NOT NULL,
            `lastAnswerId` TEXT,
            `wrongCount` INTEGER NOT NULL,
            `correctStreak` INTEGER NOT NULL,
            `mastered` INTEGER NOT NULL,
            `masteredAt` INTEGER,
            `nextReviewAt` INTEGER,
            `updatedAtMs` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`wrongId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_wrong_item_ownerUserId` ON `quiz_wrong_item` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_wrong_item_questionId` ON `quiz_wrong_item` (`questionId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_wrong_item_mastered` ON `quiz_wrong_item` (`mastered`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_wrong_item_syncState` ON `quiz_wrong_item` (`syncState`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_favorite` (
            `favoriteId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `questionId` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`favoriteId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_favorite_ownerUserId` ON `quiz_favorite` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_favorite_questionId` ON `quiz_favorite` (`questionId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_favorite_syncState` ON `quiz_favorite` (`syncState`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_import_batch` (
            `batchId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `fileName` TEXT NOT NULL,
            `fileType` TEXT NOT NULL,
            `totalRows` INTEGER NOT NULL,
            `successRows` INTEGER NOT NULL,
            `failedRows` INTEGER NOT NULL,
            `errorReportJson` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            PRIMARY KEY(`batchId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_import_batch_ownerUserId` ON `quiz_import_batch` (`ownerUserId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_import_batch_createdAt` ON `quiz_import_batch` (`createdAt`)",

        """
        CREATE TABLE IF NOT EXISTS `quiz_share` (
            `shareId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `bankId` TEXT NOT NULL,
            `shareCode` TEXT NOT NULL,
            `visibility` TEXT NOT NULL,
            `expiresAt` INTEGER,
            `revokedAt` INTEGER,
            `createdAt` INTEGER NOT NULL,
            `syncState` TEXT NOT NULL,
            `deletedAt` INTEGER,
            PRIMARY KEY(`shareId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_quiz_share_ownerUserId` ON `quiz_share` (`ownerUserId`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_quiz_share_shareCode` ON `quiz_share` (`shareCode`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_share_bankId` ON `quiz_share` (`bankId`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_share_syncState` ON `quiz_share` (`syncState`)",
    )
}

/**
 * v12 → v13：题目表新增配图列。
 *
 * 图片以 data URL JSON 数组存储，只有新增一列，既有题目、错题与作答记录
 * 全部保持原样；旧题读到的 imagesJson 为 null。
 */
internal object MigrationV12V13 {
    val STATEMENTS: List<String> = listOf(
        "ALTER TABLE `quiz_question` ADD COLUMN `imagesJson` TEXT",
        "ALTER TABLE `quiz_question` ADD COLUMN `answerImagesJson` TEXT",
    )
}

/**
 * v13 → v14：题库绑定课程 + 自动生成题库/题目的稳定来源标识。
 *
 * 只新增可空列与索引，既有题库、题目、作答记录全部保持原样：
 * - `quiz_bank.boundCourseName`：自建题库可绑定课程；学习通自动生成的题库自动绑定来源课程；
 * - `quiz_bank.sourceKey` / `quiz_question.sourceKey`：自动生成题库的唯一标识，
 *   重复同步同一份作业/考试时按它增量更新，不会重复建库或重复加题。
 */
internal object MigrationV13V14 {
    val STATEMENTS: List<String> = listOf(
        "ALTER TABLE `quiz_bank` ADD COLUMN `boundCourseName` TEXT",
        "ALTER TABLE `quiz_bank` ADD COLUMN `sourceKey` TEXT",
        "ALTER TABLE `quiz_bank` ADD COLUMN `sourceUrl` TEXT",
        "CREATE INDEX IF NOT EXISTS `index_quiz_bank_sourceKey` ON `quiz_bank` (`ownerUserId`, `sourceKey`)",
        "ALTER TABLE `quiz_question` ADD COLUMN `sourceKey` TEXT",
        "CREATE INDEX IF NOT EXISTS `index_quiz_question_sourceKey` ON `quiz_question` (`bankId`, `sourceKey`)",
    )
}

/**
 * v14 → v15：新增学习通课程黑名单表（按课程记录不加入题库的作业/考试）。
 *
 * 纯新增表，不动任何已有数据。生成与同步更新时按 `taskKey` 跳过黑名单任务。
 */
internal object MigrationV14V15 {
    val STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS `chaoxing_task_blacklist` (
            `blacklistId` TEXT NOT NULL,
            `ownerUserId` TEXT NOT NULL,
            `courseId` TEXT NOT NULL,
            `taskKey` TEXT NOT NULL,
            `courseName` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            PRIMARY KEY(`blacklistId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_chaoxing_task_blacklist_ownerUserId_courseId` " +
            "ON `chaoxing_task_blacklist` (`ownerUserId`, `courseId`)",
    )
}

@Database(
    entities = [
        LocalEntry::class,
        LocalTombstone::class,
        LocalTerm::class,
        LocalOverride::class,
        LocalSchedule::class,
        LocalTodo::class,
        ChaoxingCourse::class,
        ChaoxingTask::class,
        ChaoxingChapter::class,
        ChaoxingTaskBlacklist::class,
        StudyCountdown::class,
        QuizBank::class,
        QuizQuestion::class,
        QuizSession::class,
        QuizAnswer::class,
        QuizWrongItem::class,
        QuizFavorite::class,
        QuizImportBatch::class,
        QuizShare::class,
    ],
    version = 15,
    exportSchema = true,
)
abstract class CampusLinkDatabase : RoomDatabase() {
    abstract fun timetableDao(): TimetableDao
    abstract fun tombstoneDao(): TombstoneDao
    abstract fun termDao(): TermDao
    abstract fun overrideDao(): OverrideDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun todoDao(): TodoDao
    abstract fun chaoxingDao(): ChaoxingDao
    abstract fun chaoxingTaskBlacklistDao(): ChaoxingTaskBlacklistDao
    abstract fun studyCountdownDao(): StudyCountdownDao
    abstract fun quizBankDao(): QuizBankDao
    abstract fun quizQuestionDao(): QuizQuestionDao
    abstract fun quizSessionDao(): QuizSessionDao
    abstract fun quizAnswerDao(): QuizAnswerDao
    abstract fun quizWrongDao(): QuizWrongDao
    abstract fun quizFavoriteDao(): QuizFavoriteDao
    abstract fun quizImportBatchDao(): QuizImportBatchDao
    abstract fun quizShareDao(): QuizShareDao

    companion object {
        private const val DB_NAME = "campuslink.db"

        /**
         * ⚠️ 升级一律走显式迁移，**绝不**用 `fallbackToDestructiveMigration()`。
         * 那意味着任何 schema 变更都会直接清空用户的本地课表 ——
         * 对一款"离线优先、课表存在本机"的应用来说，这是最不可接受的失败方式。
         * 课表是用户自己一条条录进来的，丢了没法恢复。
         *
         * 降级才允许重建：降级没有可回放的路径，保留旧库反而打不开。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV1V2.STATEMENTS.forEach(db::execSQL)
            }
        }

        /**
         * v2 → v3：新增自建作息表。
         *
         * 纯新增表，不动任何已有数据 —— 但仍然要写显式迁移，
         * 不能靠 fallbackToDestructiveMigration 把用户课表清掉。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV2V3.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** v3 → v4：新增待办事项。同样是纯新增表，不动已有数据 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV5V6.STATEMENTS.forEach(db::execSQL)
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV4V5.STATEMENTS.forEach(db::execSQL)
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV3V4.STATEMENTS.forEach(db::execSQL)
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV6V7.STATEMENTS.forEach(db::execSQL)
            }
        }

        /**
         * v7 → v8：去掉 AI 学习规划的两张表。
         *
         * 同样是显式迁移 —— 哪怕删的是没人用的表，也不能靠
         * fallbackToDestructiveMigration 把用户课表一起清掉。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV7V8.STATEMENTS.forEach(db::execSQL)
            }
        }

        /**
         * v8 → v9：把预置的考试倒计时换成用户自定义的倒计时。
         *
         * 同样是显式迁移 —— 删种子数据也不能靠 fallbackToDestructiveMigration，
         * 那会把用户的课表和待办一起清掉。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV8V9.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** 见 [MigrationV10V11]：只给作业表加"得分"列 */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV9V10.STATEMENTS.forEach(db::execSQL)
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV10V11.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** v11 → v12：新增刷题模块 8 张表，不动任何已有数据 */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV11V12.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** v12 → v13：题目表新增配图列；旧题保留，imagesJson 为空 */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV12V13.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** v13 → v14：题库绑定课程列 + 自动生成题库/题目的稳定来源标识列；旧数据保留 */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV13V14.STATEMENTS.forEach(db::execSQL)
            }
        }

        /** v14 → v15：新增学习通课程黑名单表；旧数据全部保留 */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationV14V15.STATEMENTS.forEach(db::execSQL)
            }
        }

        @Volatile
        private var instance: CampusLinkDatabase? = null

        fun get(context: Context): CampusLinkDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CampusLinkDatabase::class.java,
                    DB_NAME,
                )
                    // 只允许降级时重建；升级一律走显式迁移，绝不静默清库
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                        MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                        MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
                    )
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { instance = it }
            }
    }
}
