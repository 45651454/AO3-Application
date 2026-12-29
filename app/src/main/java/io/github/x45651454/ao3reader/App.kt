package io.github.x45651454.ao3reader

import android.app.Application
import io.github.x45651454.ao3reader.data.Ao3Client
import io.github.x45651454.ao3reader.data.LibraryDb
import io.github.x45651454.ao3reader.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val repo: Repo by lazy { Repo(Ao3Client(this), LibraryDb(this)) }

    /**
     * 应用级协程域：跟随进程存活，不随任何界面销毁。
     * 用于「离开页面后也必须完成」的写操作（如退出阅读页时落盘阅读进度），
     *  composable 的 rememberCoroutineScope 在 onDispose 后会被取消，办不到这件事。
     */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
