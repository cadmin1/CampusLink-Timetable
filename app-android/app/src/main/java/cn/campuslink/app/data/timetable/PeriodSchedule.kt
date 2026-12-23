package cn.campuslink.app.data.timetable

import java.time.LocalTime

/**
 * 一节课的起止时间。
 *
 * 存字符串而不是 `LocalTime`：作息表是**静态展示数据**，
 * 不需要参与计算，字符串还能原样保留 `8:25` 这种不补零的写法。
 */
data class PeriodTime(
    val index: Int,
    val start: String,
    val end: String,
) {
    /** `8:25-9:05` */
    val range: String get() = "$start-$end"
}

/**
 * 一套作息时间表。
 *
 * 为什么要内置：课表里只有"第 3-4 节"，但用户真正想知道的是
 * **"我几点要去上课"**。各校作息完全不同（有的 8:00 上课，有的 8:25），
 * 所以做成可切换的预设，同校的人直接选。
 */
data class PeriodSchedule(
    val id: String,
    val name: String,
    val periods: List<PeriodTime>,
    /** 早自修 / 预备铃这类补充信息，只在设置页展示 */
    val note: String? = null,
    /** 内置方案（不可编辑、不可删除） */
    val builtIn: Boolean = false,
    /** 共享来源的创建者昵称；自建或内置为 null */
    val authorName: String? = null,
) {
    fun timeOf(period: Int): PeriodTime? = periods.firstOrNull { it.index == period }

    /** 某个节次区间的起止，如 `3-4 节` → `10:00-11:25` */
    fun rangeOf(startPeriod: Int, endPeriod: Int): String? {
        val a = timeOf(startPeriod) ?: return null
        val b = timeOf(endPeriod) ?: return null
        return "${a.start}-${b.end}"
    }

    /** 左侧时间轴用的简写，只取开始时间 */
    fun startOf(period: Int): String? = timeOf(period)?.start

    /** 第 `period` 节的开始时刻（用于倒计时判断） */
    fun startAt(period: Int): LocalTime? = parseHm(timeOf(period)?.start)

    /** 第 `period` 节的结束时刻 */
    fun endAt(period: Int): LocalTime? = parseHm(timeOf(period)?.end)

    /**
     * 现在处于第几节。不在任何一节内时返回 null。
     *
     * 只看正课时间：课间与早自修不参与判断，否则"课间算不算在上课"
     * 会让进度条显示成"正在上 早自修"这种没用的信息。
     */
    fun periodAt(now: LocalTime): Int? = periods.firstOrNull { p ->
        val s = parseHm(p.start) ?: return@firstOrNull false
        val e = parseHm(p.end) ?: return@firstOrNull false
        !now.isBefore(s) && now.isBefore(e)
    }?.index

    /** 下一个即将开始的节次（含开始时刻） */
    fun nextPeriodAfter(now: LocalTime): PeriodTime? = periods.firstOrNull { p ->
        val s = parseHm(p.start) ?: return@firstOrNull false
        now.isBefore(s)
    }

    /**
     * 按休息时间把节次切成几段（上午 / 下午 / 晚上）。
     *
     * 课表左侧原本是 13 行连续的数字，一路读下来像一堵数字墙。
     * 而大学作息天然是分段的 —— 中间隔着午休和晚饭。
     * 按 [GROUP_GAP_MINUTES] 切一刀，13 行就变成 4-5 行一组，
     * 视觉负担立刻下来，而且"上午几节、下午几节"本来就是学生脑子里的分法。
     *
     * 切分依据是**两节之间的实际间隔**，不是写死的节次号 ——
     * 有的学校上午 4 节、有的 5 节，写死就会切错地方。
     */
    fun groups(gapMinutes: Int = GROUP_GAP_MINUTES): List<List<PeriodTime>> {
        if (periods.isEmpty()) return emptyList()
        val out = mutableListOf<MutableList<PeriodTime>>()
        var current = mutableListOf(periods.first())

        for (i in 1 until periods.size) {
            val prevEnd = parseHm(periods[i - 1].end)
            val thisStart = parseHm(periods[i].start)
            val gap = if (prevEnd != null && thisStart != null) {
                java.time.Duration.between(prevEnd, thisStart).toMinutes()
            } else {
                0L
            }
            if (gap >= gapMinutes) {
                out.add(current)
                current = mutableListOf(periods[i])
            } else {
                current.add(periods[i])
            }
        }
        out.add(current)
        return out
    }

    /**
     * 带名称的分组。
     *
     * 名称按**该组第一节的开始时刻**推断，不写死节次号 ——
     * 各校上午排 4 节还是 5 节不一样，写死就会张冠李戴。
     */
    fun labeledGroups(gapMinutes: Int = GROUP_GAP_MINUTES): List<PeriodGroup> =
        groups(gapMinutes).map { group ->
            val start = parseHm(group.firstOrNull()?.start)
            val label = when {
                start == null -> "其他"
                start < LocalTime.of(8, 0) -> "早自习"
                start < LocalTime.of(12, 0) -> "上午"
                start < LocalTime.of(18, 0) -> "下午"
                else -> "晚上"
            }
            PeriodGroup(label, group)
        }

    /** 某节属于第几组（从 0 开始）；找不到返回 -1 */
    fun groupIndexOf(period: Int, gapMinutes: Int = GROUP_GAP_MINUTES): Int =
        groups(gapMinutes).indexOfFirst { group -> group.any { it.index == period } }

    /** 该组是否是新一段的开始（用于在时间轴上画分隔线） */
    fun isGroupStart(period: Int, gapMinutes: Int = GROUP_GAP_MINUTES): Boolean =
        groups(gapMinutes).any { it.firstOrNull()?.index == period }

    companion object {
        /**
         * 间隔超过这个分钟数就认为跨了段（午休 / 晚饭）。
         *
         * 60 分钟：课间最长也就二三十分钟，而午休普遍在一小时以上，
         * 这条线能把两者干净地分开。
         */
        const val GROUP_GAP_MINUTES = 60

        /**
         * 解析 `8:25`。
         *
         * 不能用 `LocalTime.parse` —— 它要求 `08:25` 这种补零写法，
         * 而作息表里写的是 `8:25`，直接 parse 会抛异常。
         */
        fun parseHm(hm: String?): LocalTime? {
            val raw = hm?.trim() ?: return null
            val parts = raw.split(':')
            if (parts.size != 2) return null
            val h = parts[0].trim().toIntOrNull() ?: return null
            val m = parts[1].trim().toIntOrNull() ?: return null
            return runCatching { LocalTime.of(h, m) }.getOrNull()
        }
    }
}

/**
 * 内置作息方案。
 *
 * 目前只有之江学院一份是**按官方作息表逐条核对录入**的，
 * 其余为常见作息。宁可少而准：错的时间会让学生迟到。
 */
/**
 * 自建作息表的存储格式：`1|8:25|9:05;2|9:10|9:50;…`
 *
 * 没用 JSON：只有三个定长字段，用 JSON 还得引 TypeConverter，
 * 而且出错时一眼看不出坏在哪。这个格式人眼可读、能直接手改。
 */
internal object ScheduleCodec {

    fun encode(periods: List<PeriodTime>): String =
        periods.joinToString(";") { "${it.index}|${it.start}|${it.end}" }

    /**
     * 解析。**遇到坏数据跳过而不是抛异常** ——
     * 一行坏了不该让整张作息表打不开，用户还得靠它看几点上课。
     */
    fun decode(raw: String): List<PeriodTime> =
        raw.split(';')
            .mapNotNull { seg ->
                val parts = seg.split('|')
                if (parts.size != 3) return@mapNotNull null
                val idx = parts[0].trim().toIntOrNull() ?: return@mapNotNull null
                val start = parts[1].trim()
                val end = parts[2].trim()
                if (start.isEmpty() || end.isEmpty()) return@mapNotNull null
                PeriodTime(idx, start, end)
            }
            .sortedBy { it.index }
}

/** 一组节次 + 它的时段名称 */
data class PeriodGroup(
    val label: String,
    val periods: List<PeriodTime>,
) {
    val firstIndex: Int get() = periods.firstOrNull()?.index ?: 0
    val lastIndex: Int get() = periods.lastOrNull()?.index ?: 0
}

object PeriodSchedules {

    /** 无作息表：只显示节次，不显示时间 */
    val NONE_ID = "none"

    /**
     * 浙江工业大学之江学院。
     *
     * 数据来源：学校《课程时间表》。注意 11 节是 19:11 开始 ——
     * 与 10 节只隔 1 分钟，看着奇怪但原表如此，照抄不作"修正"。
     */
    val ZHIJIANG = PeriodSchedule(
        id = "zhijiang",
        name = "之江学院",
        periods = listOf(
            PeriodTime(1, "8:25", "9:05"),
            PeriodTime(2, "9:10", "9:50"),
            PeriodTime(3, "10:00", "10:40"),
            PeriodTime(4, "10:45", "11:25"),
            PeriodTime(5, "11:30", "12:10"),
            PeriodTime(6, "13:20", "14:00"),
            PeriodTime(7, "14:05", "14:45"),
            PeriodTime(8, "14:55", "15:35"),
            PeriodTime(9, "15:40", "16:20"),
            PeriodTime(10, "18:30", "19:10"),
            PeriodTime(11, "19:11", "19:50"),
            PeriodTime(12, "19:51", "20:30"),
            PeriodTime(13, "20:31", "21:10"),
        ),
        note = "早自修 7:50-8:15 · 预备上课 8:20 · 下午预备 13:15",
        builtIn = true,
    )

    /** 常见作息（8:00 上课，45 分钟一节） */
    val COMMON = PeriodSchedule(
        id = "common",
        name = "通用（8:00 上课）",
        periods = listOf(
            PeriodTime(1, "8:00", "8:45"),
            PeriodTime(2, "8:55", "9:40"),
            PeriodTime(3, "10:00", "10:45"),
            PeriodTime(4, "10:55", "11:40"),
            PeriodTime(5, "14:00", "14:45"),
            PeriodTime(6, "14:55", "15:40"),
            PeriodTime(7, "16:00", "16:45"),
            PeriodTime(8, "16:55", "17:40"),
            PeriodTime(9, "19:00", "19:45"),
            PeriodTime(10, "19:55", "20:40"),
        ),
        builtIn = true,
    )

    /** 下拉里按这个顺序展示 */
    val ALL: List<PeriodSchedule> = listOf(ZHIJIANG, COMMON)

    fun byId(id: String?): PeriodSchedule? =
        ALL.firstOrNull { it.id == id }
}
