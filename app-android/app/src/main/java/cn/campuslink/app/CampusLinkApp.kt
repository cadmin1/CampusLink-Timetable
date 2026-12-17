package cn.campuslink.app

import android.app.Application
import cn.campuslink.app.data.SessionStore
import cn.campuslink.app.data.TimetableRepository
import cn.campuslink.app.data.local.CampusLinkDatabase
import cn.campuslink.app.data.remote.ApiClient

/**
 * 应用入口与极简依赖容器。
 *
 * 第一版刻意不引入 DI 框架：模块数量少，手写容器更透明、启动更快。
 * 当模块超过 15 个或出现多环境配置需求时再考虑 Hilt。
 */
class CampusLinkApp : Application() {

    lateinit var sessionStore: SessionStore
        private set
    lateinit var apiClient: ApiClient
        private set
    lateinit var repository: TimetableRepository
        private set

    /** 刷题模块仓储：本地优先 + 账号隔离 + 云端同步 */
    lateinit var quizRepository: cn.campuslink.app.data.quiz.QuizRepository
        private set

    /**
     * 数据库直连入口。
     *
     * 给学习通用：作业缓存与考试倒计时是纯本机数据，
     * 不经过 TimetableRepository 那套"本地写 → 排队上传"的同步链路
     * （这些数据本来就不该上云）。让仓库层转一道手只会多一层无意义的转发。
     */
    val database: CampusLinkDatabase
        get() = CampusLinkDatabase.get(this)

    override fun onCreate() {
        // 必须第一个装：后面任何一步崩了都要能记下来。
        // 装了之后 App 照常崩（不吞异常），但会在 files/logs/last-crash.txt
        // 留下堆栈，下次启动时展示给用户。
        CrashLog.install(this)
        super.onCreate()
        instance = this
        sessionStore = SessionStore(this)
        apiClient = ApiClient()
        repository = TimetableRepository(CampusLinkDatabase.get(this), apiClient)
        quizRepository = cn.campuslink.app.data.quiz.QuizRepository(CampusLinkDatabase.get(this), repository)
    }

    companion object {
        lateinit var instance: CampusLinkApp
            private set

        fun of(app: Application): CampusLinkApp = app as CampusLinkApp
    }
}
