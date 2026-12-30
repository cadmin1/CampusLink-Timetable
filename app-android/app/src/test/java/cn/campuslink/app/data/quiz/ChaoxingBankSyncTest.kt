package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.chaoxing.ChaoxingOption
import cn.campuslink.app.data.chaoxing.ChaoxingQuestion
import cn.campuslink.app.data.chaoxing.ChaoxingQuestionType
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.QuizQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 学习通题库生成：唯一标识、确定性主键、增量同步计划（不重复加题）。 */
class ChaoxingBankSyncTest {

    private fun task(
        title: String = "第三章作业",
        kind: String = ChaoxingTask.KIND_HOMEWORK,
        courseId: String = "267335333",
        detailUrl: String = "https://mooc1.chaoxing.com/mooc-ans/mooc2/work/task?courseId=267335333&classId=1&cpi=2&workId=12345&answerId=9&enc=aaa",
    ) = ChaoxingTask(
        taskId = "t1",
        courseId = courseId,
        courseName = "数据结构",
        kind = kind,
        title = title,
        statusRaw = "已完成",
        pending = false,
        deadline = null,
        deadlineRaw = null,
        detailUrl = detailUrl,
        fetchedAt = 0L,
    )

    private fun cq(
        qid: String = "406237273",
        type: String = ChaoxingQuestionType.SINGLE,
        stem: String = "图中有关路径的定义是( )。",
        answers: List<String> = listOf("B"),
        options: List<ChaoxingOption> = listOf(
            ChaoxingOption("A", "定义一"),
            ChaoxingOption("B", "定义二"),
            ChaoxingOption("C", "定义三"),
        ),
    ) = ChaoxingQuestion(qid, "单选题", type, stem, options, answers, null, emptyList(), emptyList(), emptyList())

    private fun generated(bankKey: String, q: ChaoxingQuestion, index: Int = 0, bankId: String = "CB-x"): GeneratedQuestion {
        val key = ChaoxingBankMapper.questionSourceKey(bankKey, q, index)
        return GeneratedQuestion(
            sourceKey = key,
            model = ChaoxingBankMapper.toModel(ChaoxingBankMapper.questionId(key), bankId, key, q),
        )
    }

    @Test
    fun `题库唯一标识只看课程类型和作业id忽略会过期的enc`() {
        val a = task(detailUrl = "https://mooc1.chaoxing.com/mooc-ans/mooc2/work/task?courseId=267335333&workId=12345&enc=aaa&cpi=1")
        val b = task(detailUrl = "https://mooc1.chaoxing.com/mooc-ans/mooc2/work/task?courseId=267335333&workId=12345&enc=bbb&cpi=2")
        assertEquals("CHAOXING:267335333:HOMEWORK:12345", ChaoxingBankMapper.bankSourceKey(a))
        assertEquals(ChaoxingBankMapper.bankSourceKey(a), ChaoxingBankMapper.bankSourceKey(b))
    }

    @Test
    fun `考试用examId且与作业区分`() {
        val exam = task(
            kind = ChaoxingTask.KIND_EXAM,
            courseId = "1",
            detailUrl = "https://mooc1.chaoxing.com/mooc-ans/mooc2/exam/test?courseId=1&examId=888&enc=x",
        )
        assertEquals("CHAOXING:1:EXAM:888", ChaoxingBankMapper.bankSourceKey(exam))
        assertNotEquals(ChaoxingBankMapper.bankSourceKey(exam), ChaoxingBankMapper.bankSourceKey(task(courseId = "1")))
    }

    @Test
    fun `题目来源标识优先题目id且主键确定性生成`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val q1 = ChaoxingBankMapper.questionSourceKey(bankKey, cq(), 0)
        val q2 = ChaoxingBankMapper.questionSourceKey(bankKey, cq(stem = "题干改了"), 5)
        assertEquals("$bankKey:Q:406237273", q1)
        assertEquals(q1, q2)
        assertEquals(ChaoxingBankMapper.questionId(q1), ChaoxingBankMapper.questionId(q2))
        assertTrue(ChaoxingBankMapper.questionId(q1).startsWith("CQ-"))
        assertEquals(27, ChaoxingBankMapper.questionId(q1).length)
    }

    @Test
    fun `没有题目id时用题干哈希兜底且不同题不同标识`() {
        val bankKey = "CHAOXING:1:HOMEWORK:2"
        val a = ChaoxingBankMapper.questionSourceKey(bankKey, cq(qid = "", stem = "题目甲"), 0)
        val b = ChaoxingBankMapper.questionSourceKey(bankKey, cq(qid = "", stem = "题目乙"), 1)
        assertNotEquals(a, b)
        assertTrue(a.contains(":H:"))
        assertEquals(a, ChaoxingBankMapper.questionSourceKey(bankKey, cq(qid = "", stem = "题目甲"), 0))
    }

    @Test
    fun `映射规则题型选项答案与标签`() {
        val bankKey = "CHAOXING:1:HOMEWORK:2"
        val q = cq(
            type = ChaoxingQuestionType.MULTIPLE,
            answers = listOf("B", "A"),
        ).copy(knowledgePoints = listOf("图", "路径", "图"))
        val g = generated(bankKey, q)
        assertEquals(QuizQuestion.MULTIPLE, g.model.type)
        assertEquals(listOf("A", "B"), g.model.answers)
        assertEquals(listOf("A", "B", "C"), g.model.options.map { it.id })
        assertEquals(QuizQuestion.SOURCE_CHAOXING, g.model.source)
        assertEquals(listOf("图", "路径"), g.model.tags)
        assertEquals(2, g.model.difficulty)
        assertFalse(g.model.hasNoStandardAnswer)
    }

    @Test
    fun `没有正确答案时答案留空`() {
        val bankKey = "CHAOXING:1:HOMEWORK:2"
        val g = generated(bankKey, cq(answers = emptyList()))
        assertTrue(g.model.answers.isEmpty())
        assertTrue(g.model.hasNoStandardAnswer)
    }

    @Test
    fun `答案规范化只保留合法选项字母`() {
        assertEquals(listOf("A"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.SINGLE, listOf("A. 先进先出")))
        assertEquals(listOf("A", "C"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.MULTIPLE, listOf("AC", "c")))
        assertEquals(listOf("T"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.TRUE_FALSE, listOf("对")))
        assertEquals(listOf("F"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.TRUE_FALSE, listOf("错误")))
        assertEquals(listOf("F"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.TRUE_FALSE, listOf("不正确")))
        assertEquals(listOf("F"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.TRUE_FALSE, listOf("不对")))
        assertEquals(listOf("T"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.TRUE_FALSE, listOf("√")))
        assertTrue(ChaoxingBankMapper.normalizeAnswers(QuizQuestion.SINGLE, listOf("  ")).isEmpty())
        assertEquals(listOf("栈顶", "栈底"), ChaoxingBankMapper.normalizeAnswers(QuizQuestion.BLANK, listOf("(1) 栈顶", "(2) 栈底")))
    }

    @Test
    fun `不同账号在同一设备上生成同一作业时主键互不覆盖`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val sourceKey = ChaoxingBankMapper.questionSourceKey(bankKey, cq(), 0)
        assertNotEquals(ChaoxingBankMapper.bankId("userA", bankKey), ChaoxingBankMapper.bankId("userB", bankKey))
        assertNotEquals(ChaoxingBankMapper.questionId(sourceKey, "userA"), ChaoxingBankMapper.questionId(sourceKey, "userB"))
        // 同一账号重复生成保持稳定
        assertEquals(ChaoxingBankMapper.questionId(sourceKey, "userA"), ChaoxingBankMapper.questionId(sourceKey, "userA"))
        assertTrue(ChaoxingBankMapper.questionId(sourceKey, "userA").startsWith("CQ-"))
    }

    @Test
    fun `首次同步全部新增且主键与来源标识绑定`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val incoming = listOf(
            generated(bankKey, cq(qid = "1", stem = "题一"), 0),
            generated(bankKey, cq(qid = "2", stem = "题二"), 1),
        )
        val plan = ChaoxingBankSyncPlan.plan(emptyList(), incoming, "u1")
        assertEquals(2, plan.inserts.size)
        assertEquals(0, plan.updates.size)
        assertEquals(0, plan.unchanged)
        assertTrue(plan.removals.isEmpty())
        plan.inserts.forEach { (key, id) ->
            assertEquals(ChaoxingBankMapper.questionId(key), id)
        }
    }

    @Test
    fun `再次同步内容不变时不新增不更新`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val incoming = listOf(
            generated(bankKey, cq(qid = "1", stem = "题一"), 0),
            generated(bankKey, cq(qid = "2", stem = "题二"), 1),
        )
        val existing = incoming.mapIndexed { i, g ->
            g.model.toEntity("u1", "SYNCED", createdAt = 100L, updatedAt = 200L, sourceKey = g.sourceKey)
        }
        val plan = ChaoxingBankSyncPlan.plan(existing, incoming, "u1")
        assertTrue(plan.inserts.isEmpty())
        assertTrue(plan.updates.isEmpty())
        assertEquals(2, plan.unchanged)
        assertTrue(plan.removals.isEmpty())
    }

    @Test
    fun `作业更新后同一题更新新题新增消失的题移除`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val oldIncoming = listOf(
            generated(bankKey, cq(qid = "1", stem = "题一", answers = listOf("A")), 0),
            generated(bankKey, cq(qid = "2", stem = "题二"), 1),
        )
        val existing = oldIncoming.mapIndexed { i, g ->
            g.model.toEntity("u1", "SYNCED", createdAt = 100L + i, updatedAt = 200L, sourceKey = g.sourceKey)
        }
        // 老师改了第 1 题答案、删了第 2 题、新增第 3 题
        val newIncoming = listOf(
            generated(bankKey, cq(qid = "1", stem = "题一", answers = listOf("B")), 0),
            generated(bankKey, cq(qid = "3", stem = "题三"), 1),
        )
        val plan = ChaoxingBankSyncPlan.plan(existing, newIncoming, "u1")
        assertEquals(1, plan.inserts.size)
        assertEquals("$bankKey:Q:3", plan.inserts.single().first)
        assertEquals(1, plan.updates.size)
        assertEquals(existing[0].questionId, plan.updates.single().first.questionId)
        assertEquals(listOf("B"), plan.updates.single().second.model.answers)
        assertEquals(0, plan.unchanged)
        assertEquals(1, plan.removals.size)
        assertEquals(existing[1].questionId, plan.removals.single().questionId)
    }

    @Test
    fun `已软删的题重新出现时复用原主键恢复`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val g = generated(bankKey, cq(qid = "1", stem = "题一"), 0)
        val tombstone = g.model.toEntity("u1", "SYNCED", createdAt = 100L, updatedAt = 200L, sourceKey = g.sourceKey)
            .copy(deletedAt = 300L)
        val plan = ChaoxingBankSyncPlan.plan(listOf(tombstone), listOf(g), "u1")
        assertTrue(plan.inserts.isEmpty())
        assertEquals(1, plan.updates.size)
        assertEquals(tombstone.questionId, plan.updates.single().first.questionId)
        assertTrue(plan.removals.isEmpty())
    }

    @Test
    fun `手动添加的题不会被同步移除`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val manual = QuizQuestion(
            questionId = "QQ-manual",
            bankId = "CB-x",
            ownerUserId = "u1",
            type = QuizQuestion.SINGLE,
            stem = "手动加的题",
            optionsJson = null,
            answerJson = "[\"A\"]",
            analysis = null,
            tagsJson = null,
            difficulty = 2,
            source = "MANUAL",
            sourceHash = "h",
            createdAt = 1L,
            updatedAt = 1L,
            syncState = "SYNCED",
            sourceKey = null,
        )
        val g = generated(bankKey, cq(qid = "1"), 0)
        val plan = ChaoxingBankSyncPlan.plan(listOf(manual), listOf(g), "u1")
        assertTrue(plan.removals.isEmpty())
        assertEquals(1, plan.inserts.size)
    }

    @Test
    fun `页面里重复的题目只生成一次`() {
        val bankKey = ChaoxingBankMapper.bankSourceKey(task())
        val g = generated(bankKey, cq(qid = "1"), 0)
        val plan = ChaoxingBankSyncPlan.plan(emptyList(), listOf(g, g.copy()), "u1")
        assertEquals(1, plan.inserts.size)
    }

    @Test
    fun `页面只解析出少量题时判定为异常骤减`() {
        assertTrue(ChaoxingBankSyncPlan.looksLikeAbnormalDrop(79, 1))
        assertTrue(ChaoxingBankSyncPlan.looksLikeAbnormalDrop(20, 9))
        assertFalse(ChaoxingBankSyncPlan.looksLikeAbnormalDrop(20, 10))
        assertFalse(ChaoxingBankSyncPlan.looksLikeAbnormalDrop(79, 70))
        assertFalse(ChaoxingBankSyncPlan.looksLikeAbnormalDrop(5, 1))
    }

    @Test
    fun `无答案题内容哈希稳定且不同答案哈希不同`() {
        val h1 = ChaoxingBankMapper.contentHash("题干", emptyList())
        val h2 = ChaoxingBankMapper.contentHash("题干", listOf("B"))
        assertNotEquals(h1, h2)
        assertEquals(h1, ChaoxingBankMapper.contentHash(" 题干 ", emptyList()))
    }

    @Test
    fun `课程题库来源标识与任务标识解析`() {
        val key = ChaoxingBankMapper.courseBankSourceKey("268328907")
        assertEquals("CHAOXING:COURSE:268328907", key)
        assertEquals("268328907", ChaoxingBankMapper.courseIdOf(key))
        // 旧单任务标识不是课程题库
        assertEquals(null, ChaoxingBankMapper.courseIdOf("CHAOXING:268328907:EXAM:T123"))
        assertEquals(null, ChaoxingBankMapper.courseIdOf(null))

        val t1 = ChaoxingBankMapper.bankSourceKey(task(title = "作业一", detailUrl = "https://x/work?courseId=267335333&workId=111"))
        val t2 = ChaoxingBankMapper.bankSourceKey(task(title = "考试一", kind = ChaoxingTask.KIND_EXAM, detailUrl = "https://x/exam?courseId=267335333&examId=222"))
        val k1 = ChaoxingBankMapper.questionSourceKey(t1, cq(qid = "q1"), 0)
        val k2 = ChaoxingBankMapper.questionSourceKey(t2, cq(qid = "q1"), 0)
        // 同一课程下两个任务的同题号题目，sourceKey 不同（靠 taskKey 前缀区分）
        assertNotEquals(k1, k2)
        assertEquals(t1, ChaoxingBankMapper.taskKeyOf(k1))
        assertEquals(t2, ChaoxingBankMapper.taskKeyOf(k2))
        val hashKey = ChaoxingBankMapper.questionSourceKey(t1, cq(qid = "", stem = "无题号题"), 3)
        assertEquals(t1, ChaoxingBankMapper.taskKeyOf(hashKey))
    }

    @Test
    fun `同步只抓新任务时不删除旧任务的题`() {
        val oldTask = ChaoxingBankMapper.bankSourceKey(task(title = "旧作业", detailUrl = "https://x/work?courseId=267335333&workId=111"))
        val newTask = ChaoxingBankMapper.bankSourceKey(task(title = "新考试", kind = ChaoxingTask.KIND_EXAM, detailUrl = "https://x/exam?courseId=267335333&examId=222"))
        val oldG = generated(oldTask, cq(qid = "1"), 0)
        val existing = oldG.model.toEntity("u1", "SYNCED", sourceKey = oldG.sourceKey)
        val newG = generated(newTask, cq(qid = "2"), 0)
        // 只抓了新任务，可移除范围只限新任务 → 旧任务的题不能被删
        val plan = ChaoxingBankSyncPlan.plan(listOf(existing), listOf(newG), "u1", removableTaskKeys = setOf(newTask))
        assertTrue(plan.removals.isEmpty())
        assertEquals(1, plan.inserts.size)
        // 不传 removableTaskKeys（旧行为）：旧题会被判定移除
        val planAll = ChaoxingBankSyncPlan.plan(listOf(existing), listOf(newG), "u1")
        assertEquals(1, planAll.removals.size)
    }

    @Test
    fun `黑名单主键按账号与任务标识确定性生成`() {
        val k1 = ChaoxingBankMapper.bankSourceKey(task(detailUrl = "https://x/work?courseId=267335333&workId=111"))
        val k2 = ChaoxingBankMapper.bankSourceKey(task(detailUrl = "https://x/work?courseId=267335333&workId=111&enc=changed"))
        // enc 会刷新变化，黑名单键只看 workId
        assertEquals(k1, k2)
        val id1 = ChaoxingBankMapper.blacklistId("u1", k1)
        val id2 = ChaoxingBankMapper.blacklistId("u2", k1)
        assertTrue(id1.startsWith("CBK-"))
        assertEquals(id1, ChaoxingBankMapper.blacklistId("u1", k2))
        assertNotEquals(id1, id2)
        assertEquals("267335333", ChaoxingBankMapper.courseIdOfTaskKey(k1))
        assertEquals("", ChaoxingBankMapper.courseIdOfTaskKey("not-a-task-key"))
    }
}
