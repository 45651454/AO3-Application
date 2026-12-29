package io.github.x45651454.ao3reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.WorkDetail
import io.github.x45651454.ao3reader.data.WorkUnavailableException
import kotlinx.coroutines.CompletableDeferred

// 仅在缓存未命中时创建网页请求。离开界面、切换作品或重试时释放该请求。
internal class WorkLoader(private val repo: Repo, private val id: Long, private val useWeb: Boolean) {
    private var pending by mutableStateOf<CompletableDeferred<WorkDetail>?>(null)

    suspend fun load(): WorkDetail {
        if (!useWeb) return repo.work(id)
        return repo.work(id) {
            val request = CompletableDeferred<WorkDetail>()
            pending = request
            try {
                request.await()
            } finally {
                request.cancel()
                if (pending === request) pending = null
            }
        }
    }

    @Composable
    fun Browser() {
        val request = pending ?: return
        key(request) {
            PageBrowser(
                startUrl = Repo.workUrl(id),
                work = true,
                active = { request.isActive && pending === request },
                onCancel = { request.completeExceptionally(WorkUnavailableException("已取消加载")) },
                fail = { request.completeExceptionally(WorkUnavailableException(it)) },
                parse = { url, html -> Repo.importWork(id, url, html) },
                onSuccess = { request.complete(it) },
            )
        }
    }
}
