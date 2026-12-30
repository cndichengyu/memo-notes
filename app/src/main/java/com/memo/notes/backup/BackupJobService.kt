package com.memo.notes.backup

import android.app.job.JobParameters
import android.app.job.JobService
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 原生零依赖后台定期备份服务（通过系统 JobScheduler 调度本地与 WebDAV 云端定期快照） */
class BackupJobService : JobService() {
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext as? NotesApp ?: return false
        runningJob?.cancel()
        runningJob = app.appScope.launch(AppExecutors.io) {
            try {
                BackupManager.runDueBackups(app)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        runningJob = null
        return true
    }
}
