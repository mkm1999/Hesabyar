package ir.hesabyar.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class ReminderService : JobService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val running = ConcurrentHashMap<Int, JobParameters>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = params
        worker.execute {
            val result = runCatching {
                Store(applicationContext).use { store ->
                    val posted = store.postRules(today())
                    if (running[params.jobId] === params) reveal(store.snapshot(), posted)
                }
            }
            if (running.remove(params.jobId, params)) jobFinished(params, result.isFailure)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId, params)
        return true
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun reveal(ledger: Ledger, posted: Int) {
        val prefs = getSharedPreferences("private_settings", MODE_PRIVATE)
        if (!prefs.getBoolean("reminders", false)) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val now = today()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "یادآوری‌های مالی حساب‌یار", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        val open = ledger.openItems().filter { it.remaining > 0 && (it.entry.due ?: Long.MAX_VALUE) <= now + 1 }
        val countLent = open.count { it.entry.kind == Kind.LEND }
        val countBorrowed = open.count { it.entry.kind == Kind.BORROW }
        val instalments = ledger.items(RecordType.LOAN).sumOf { loan ->
            ledger.loanSchedule(loan, now).count { it.remaining > 0 && it.due <= now + 1 }
        }
        val cheques = ledger.items(RecordType.CHEQUE).count { it.mode == chequeModes[0] && it.day <= now + 1 }
        val recurring = ledger.entries.count { it.occurrence != null && !it.occurrence.startsWith("cheque:") && it.day == now }
        val month = PersianDate.month(now)
        val expense = ledger.period(month, now)
        val budgets = ledger.items(RecordType.BUDGET).filter { it.day == month }.map { budget ->
            val total = expense.filter { budget.link.isEmpty() || it.category == budget.link }.sumOf(Entry::expense)
            when {
                total > budget.amount -> 2
                total * 100 >= budget.amount * budget.quantity -> 1
                else -> 0
            }
        }
        val near = budgets.count { it == 1 }
        val over = budgets.count { it == 2 }
        val notices = listOf(
            countLent to ("یادآوری دریافت طلب" to "طلب سررسیدشده یا نزدیک به سررسید دارید."),
            countBorrowed to ("یادآوری پرداخت بدهی" to "بدهی سررسیدشده یا نزدیک به سررسید دارید."),
            instalments to ("یادآوری اقساط" to "قسط پرداخت‌نشده نزدیک به سررسید است."),
            cheques to ("یادآوری چک" to "سررسید چک در انتظار وصول را بررسی کنید."),
            maxOf(recurring, posted) to ("ثبت تراکنش تکرارشونده" to "دفتر مالی با تراکنش‌های دوره‌ای به‌روز شد."),
            near to ("نزدیک‌شدن به سقف بودجه" to "مصرف بودجه را بررسی کنید."),
            over to ("عبور از سقف بودجه" to "هزینه از سقف تعیین‌شده عبور کرده است.")
        )
        val intent = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notices.forEachIndexed { index, (count, label) ->
            val key = "notice_$index"
            val marker = "$now:$count"
            if (count > 0 && prefs.getString(key, "") != marker) {
                val notification = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.app_icon)
                    .setContentTitle(label.first).setContentText(label.second).setContentIntent(intent)
                    .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true).build()
                manager.notify(400 + index, notification)
                prefs.edit().putString(key, marker).apply()
            } else if (count == 0) manager.cancel(400 + index)
        }
    }

    companion object {
        private const val CHANNEL = "financial_reminders"
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val component = ComponentName(context, ReminderService::class.java)
            if (jobs.getPendingJob(410) == null) {
                jobs.schedule(JobInfo.Builder(410, component).setPersisted(true).setPeriodic(3_600_000L).build())
            }
            if (jobs.getPendingJob(411) == null) {
                jobs.schedule(JobInfo.Builder(411, component).setMinimumLatency(1_000L).setOverrideDeadline(30_000L).build())
            }
        }
    }
}
