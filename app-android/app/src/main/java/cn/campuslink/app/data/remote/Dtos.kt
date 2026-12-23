package cn.campuslink.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ApiEnvelope<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: ApiError? = null,
    val serverTime: String? = null,
)

@Serializable
data class ApiError(
    val code: String,
    val message: String,
    val details: Map<String, String>? = null,
)

@Serializable
data class TokenPair(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Int,
)

@Serializable
data class RegisterResponse(
    val tokens: TokenPair,
    val userId: String,
    val deviceId: String,
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    val deviceId: String? = null,
    val devicePlatform: String = "android",
)

@Serializable
data class RegisterRequest(
    val username: String,
    val password: String,
    val nickname: String,
    val devicePlatform: String = "android",
)

@Serializable
data class MeResponse(
    val userId: String,
    val username: String,
    val nickname: String,
    val schoolId: String,
    val role: String,
    /**
     * 服务端返回的用户状态。客户端只用「有没有值」判断登录态，
     * 不对具体取值做权限推导 —— 那类推导已全部在服务端完成。
     */
    val userState: String,
)

/** 课表条目上传（对应服务端 POST /courses/entries 的 EntryDto） */
@Serializable
data class EntryUpsertRequest(
    val entryId: String,
    val termId: String,
    val courseCode: String,
    val courseName: String,
    val teachingClassCode: String? = null,
    val teacherName: String? = null,
    val credits: Int? = null,
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val startTime: String? = null,
    val endTime: String? = null,
    val weekPattern: String,
    val weekNumbers: List<Int>? = null,
    val classroomRaw: String? = null,
    /** 个人备注：仅本人可见。服务端不会把它放进任何公开接口。 */
    val note: String? = null,
    val color: String? = null,
    val source: String = "MANUAL",
    /** 乐观锁基准版本；服务端据此判定多设备冲突 */
    val baseVersion: Int? = null,
)

@Serializable
data class EntryUpsertResponse(
    val entryId: String,
    val version: Int,
    val conflicts: List<String> = emptyList(),
)

@Serializable
data class HealthResponse(
    val ok: Boolean,
    val service: String,
    val degraded: Boolean = false,
)

// ====================================================================
// 课表导入
// ====================================================================

/** 单行问题 */
@Serializable
data class ImportIssueDto(
    /** 0 基数据行序号；-1 表示整表级问题（如缺必需列） */
    val rowIndex: Int,
    /** ERROR / WARNING */
    val level: String,
    val code: String,
    val message: String,
    val field: String? = null,
    val against: String? = null,
)

@Serializable
data class ImportNormalizedDto(
    val dayOfWeek: Int? = null,
    val periodStart: Int? = null,
    val periodEnd: Int? = null,
    val weekPattern: String? = null,
    val weekNumbers: List<Int>? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val credits: Int? = null,
)

@Serializable
data class ImportRowDto(
    val rowIndex: Int,
    val raw: List<String> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    val normalized: ImportNormalizedDto? = null,
)

@Serializable
data class ImportFieldDto(
    val field: String,
    val label: String,
    val required: Boolean,
    val mappedColumn: Int? = null,
)

@Serializable
data class ImportSummaryDto(
    val totalRows: Int = 0,
    val validRows: Int = 0,
    val errorRows: Int = 0,
    val duplicateRows: Int = 0,
    val conflictRows: Int = 0,
)

@Serializable
data class ImportPreviewDto(
    val jobId: String,
    val state: String,
    val fileType: String,
    /** 探测到的编码。CSV 中文乱码时这是第一条排查线索。 */
    val encoding: String = "utf8",
    val fileSize: Int = 0,
    val headers: List<String> = emptyList(),
    val suggestedMapping: Map<String, Int> = emptyMap(),
    val columnMapping: Map<String, Int> = emptyMap(),
    val fields: List<ImportFieldDto> = emptyList(),
    val rows: List<ImportRowDto> = emptyList(),
    val issues: List<ImportIssueDto> = emptyList(),
    val summary: ImportSummaryDto = ImportSummaryDto(),
    val expiresAt: String = "",
)

@Serializable
data class ImportMappingRequest(val mapping: Map<String, Int>)

@Serializable
data class ImportCommitRequest(
    val selectedRowIndexes: List<Int>? = null,
    val keepDuplicates: Boolean = false,
)

@Serializable
data class ImportCommitResponse(
    val jobId: String,
    val imported: Int,
    val skipped: Int,
    val conflicts: Int,
    val entryIds: List<String> = emptyList(),
)

