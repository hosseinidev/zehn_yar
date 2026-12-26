package com.example.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Tactile Claymorphism home screen widget displaying today's top ZehnYar focus tasks,
 * with direct mark-done, quick-add, and one-tap voice capture actions.
 */
class TodayTasksWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                updateWidgetsNow(appContext, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val appContext = context.applicationContext
        when (intent.action) {
            ACTION_REFRESH,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val manager = AppWidgetManager.getInstance(appContext)
                val ids = manager.getAppWidgetIds(ComponentName(appContext, TodayTasksWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        updateWidgetsNow(appContext, manager, ids)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            ACTION_COMPLETE_TASK -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                val activeOwnerId = getActiveOwnerId(appContext)
                val intentOwnerId = intent.getStringExtra(EXTRA_OWNER_ID) ?: return
                if (taskId <= 0L || intentOwnerId != activeOwnerId) return
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        completeTaskFromWidget(appContext, taskId, activeOwnerId)
                        val manager = AppWidgetManager.getInstance(appContext)
                        val ids = manager.getAppWidgetIds(ComponentName(appContext, TodayTasksWidgetProvider::class.java))
                        if (ids.isNotEmpty()) {
                            updateWidgetsNow(appContext, manager, ids)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    internal suspend fun completeTaskFromWidget(
        context: Context,
        taskId: Long,
        ownerId: String
    ) {
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context, ownerId)
        val repo = ZehnYarRepository(
            db = db,
            prefsRepo = prefsRepo,
            firestoreSync = null,
            ownerId = ownerId,
            appContext = context
        )
        val outcome = repo.completeTaskByIdDetailed(taskId) ?: return
        val scheduler = ReminderScheduler(context)
        val defaultMode = prefsRepo.getSnapshot().reminderAlertMode
        outcome.canceledReminderIds.forEach { scheduler.cancelReminder(it) }
        outcome.createdReminders.forEach { rem ->
            val mode = runCatching { ReminderAlertMode.valueOf(rem.alertMode) }.getOrDefault(defaultMode)
            val schedOutcome = scheduler.scheduleReminder(rem, mode)
            repo.updateReminderSchedulingStatus(
                reminderId = rem.id,
                state = schedOutcome.stateCode,
                scheduledAtUtc = schedOutcome.scheduledForUtc,
                error = schedOutcome.errorMessageFa
            )
        }
        val activeCloudOwner = ActiveOwnerResolver.resolveActiveOwnerId(context)
        runCatching {
            repo.rebuildTodayAdaptivePlan(
                plannerEngine = AdaptivePlannerEngine(),
                nowUtc = System.currentTimeMillis()
            )
        }
        if (CloudSyncWorker.shouldSyncForOwner(ownerId, activeCloudOwner)) {
            CloudSyncWorker.enqueue(context, activeCloudOwner)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.example.action.WIDGET_TODAY_REFRESH"
        const val ACTION_COMPLETE_TASK = "com.example.action.WIDGET_TODAY_COMPLETE_TASK"

        const val EXTRA_WIDGET_ACTION = "extra_widget_action"
        const val WIDGET_ACTION_OPEN_TODAY = "open_today"
        const val WIDGET_ACTION_QUICK_ADD = "quick_add"
        const val WIDGET_ACTION_VOICE_CAPTURE = "voice_capture"

        const val EXTRA_TASK_ID = "extra_widget_task_id"
        const val EXTRA_OWNER_ID = "extra_widget_owner_id"

        private const val PREFS_NAME = "zehnyar_widget_prefs"
        private const val KEY_ACTIVE_OWNER_ID = "active_owner_id"
        private const val MAX_VISIBLE_ROWS = 4

        private val ROW_IDS = intArrayOf(R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3)
        private val DOT_IDS = intArrayOf(R.id.widget_dot_0, R.id.widget_dot_1, R.id.widget_dot_2, R.id.widget_dot_3)
        private val TITLE_IDS = intArrayOf(
            R.id.widget_task_title_0,
            R.id.widget_task_title_1,
            R.id.widget_task_title_2,
            R.id.widget_task_title_3
        )
        private val META_IDS = intArrayOf(
            R.id.widget_task_meta_0,
            R.id.widget_task_meta_1,
            R.id.widget_task_meta_2,
            R.id.widget_task_meta_3
        )
        private val CHECK_IDS = intArrayOf(
            R.id.widget_check_0,
            R.id.widget_check_1,
            R.id.widget_check_2,
            R.id.widget_check_3
        )

        fun setActiveOwnerId(context: Context, ownerId: String) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_OWNER_ID, ownerId)
                .apply()
        }

        fun getActiveOwnerId(context: Context): String {
            return context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_OWNER_ID, "")
                .orEmpty()
        }

        fun requestRefresh(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, TodayTasksWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val intent = Intent(appContext, TodayTasksWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            appContext.sendBroadcast(intent)
        }

        internal suspend fun updateWidgetsNow(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            nowUtc: Long = System.currentTimeMillis()
        ) {
            val ownerId = getActiveOwnerId(context)
            val db = AppDatabase.getInstance(context)
            val prefs = UserPreferencesRepository(context, ownerId).getSnapshot()
            val allTasks = db.taskDao().getAllTasksOnce(ownerId)
            val views = buildRemoteViews(
                context = context,
                ownerId = ownerId,
                tasks = allTasks,
                timeZoneId = prefs.timeZoneId,
                usePersianDigits = prefs.usePersianDigits,
                prioritizeUrgentFirst = prefs.prioritizeUrgentFirst,
                nowUtc = nowUtc
            )
            appWidgetIds.forEach { widgetId ->
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }

        internal fun buildRemoteViews(
            context: Context,
            ownerId: String,
            tasks: List<TaskEntity>,
            timeZoneId: String,
            usePersianDigits: Boolean,
            prioritizeUrgentFirst: Boolean,
            nowUtc: Long
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_today_tasks)
            val todayJalali = JalaliCalendar.fromUtcMillis(nowUtc, timeZoneId)
            views.setTextViewText(R.id.widget_date, todayJalali.formatFa(usePersianDigits, includeDayOfWeek = true))

            val activeCount = tasks.count { it.status != TaskStatus.DONE.name }
            val doneToday = AdaptivePlannerEngine.countCompletedToday(tasks, nowUtc, timeZoneId)
            val openText = formatNumber(activeCount, usePersianDigits)
            val doneText = formatNumber(doneToday, usePersianDigits)
            val statLabel = if (doneToday > 0) "$openText باز • $doneText انجام" else "$openText کار باز"
            views.setTextViewText(R.id.widget_stats_pill, statLabel)

            // Header & quick action PendingIntents
            views.setOnClickPendingIntent(
                R.id.widget_header,
                buildLaunchPendingIntent(context, requestCode = 9100, action = WIDGET_ACTION_OPEN_TODAY)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_voice,
                buildLaunchPendingIntent(context, requestCode = 9101, action = WIDGET_ACTION_VOICE_CAPTURE)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_add,
                buildLaunchPendingIntent(context, requestCode = 9102, action = WIDGET_ACTION_QUICK_ADD)
            )

            val focusTasks = AdaptivePlannerEngine.selectTodayFocusCandidates(
                tasks = tasks,
                nowUtc = nowUtc,
                timeZoneId = timeZoneId,
                prioritizeUrgentFirst = prioritizeUrgentFirst
            ).take(MAX_VISIBLE_ROWS)

            if (focusTasks.isEmpty()) {
                views.setViewVisibility(R.id.widget_empty_state, View.VISIBLE)
                views.setViewVisibility(R.id.widget_tasks_container, View.GONE)
                views.setOnClickPendingIntent(
                    R.id.widget_empty_state,
                    buildLaunchPendingIntent(context, requestCode = 9103, action = WIDGET_ACTION_QUICK_ADD)
                )
            } else {
                views.setViewVisibility(R.id.widget_empty_state, View.GONE)
                views.setViewVisibility(R.id.widget_tasks_container, View.VISIBLE)
                for (i in 0 until MAX_VISIBLE_ROWS) {
                    val task = focusTasks.getOrNull(i)
                    if (task == null) {
                        views.setViewVisibility(ROW_IDS[i], View.GONE)
                    } else {
                        views.setViewVisibility(ROW_IDS[i], View.VISIBLE)
                        views.setTextViewText(TITLE_IDS[i], task.title)
                        views.setImageViewResource(DOT_IDS[i], priorityDotRes(task.priority))

                        val metaParts = mutableListOf<String>()
                        task.scheduledAtUtc?.let { utc ->
                            metaParts.add(JalaliCalendar.formatTime24h(utc, timeZoneId, usePersianDigits))
                        }
                        task.estimatedMinutes?.let { mins ->
                            metaParts.add("${formatNumber(mins, usePersianDigits)} د")
                        }
                        if (metaParts.isNotEmpty()) {
                            views.setViewVisibility(META_IDS[i], View.VISIBLE)
                            views.setTextViewText(META_IDS[i], metaParts.joinToString(" • "))
                        } else {
                            views.setViewVisibility(META_IDS[i], View.GONE)
                        }

                        views.setOnClickPendingIntent(
                            ROW_IDS[i],
                            buildLaunchPendingIntent(
                                context = context,
                                requestCode = 9200 + i,
                                action = WIDGET_ACTION_OPEN_TODAY,
                                taskId = task.id
                            )
                        )
                        views.setOnClickPendingIntent(
                            CHECK_IDS[i],
                            buildCompleteTaskPendingIntent(
                                context = context,
                                requestCode = 9300 + i,
                                taskId = task.id,
                                ownerId = ownerId
                            )
                        )
                    }
                }
            }
            return views
        }

        private fun priorityDotRes(priority: String): Int = when (priority) {
            TaskPriority.URGENT.name -> R.drawable.widget_clay_dot_coral
            TaskPriority.HIGH.name -> R.drawable.widget_clay_dot_peach
            TaskPriority.LOW.name -> R.drawable.widget_clay_dot_mint
            else -> R.drawable.widget_clay_dot_violet
        }

        private fun formatNumber(value: Int, usePersianDigits: Boolean): String {
            val raw = value.toString()
            return if (usePersianDigits) JalaliCalendar.toPersianDigits(raw) else raw
        }

        private fun buildLaunchPendingIntent(
            context: Context,
            requestCode: Int,
            action: String,
            taskId: Long = -1L
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_WIDGET_ACTION, action)
                if (taskId > 0L) {
                    putExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, taskId)
                }
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildCompleteTaskPendingIntent(
            context: Context,
            requestCode: Int,
            taskId: Long,
            ownerId: String
        ): PendingIntent {
            val intent = Intent(context, TodayTasksWidgetProvider::class.java).apply {
                action = ACTION_COMPLETE_TASK
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_OWNER_ID, ownerId)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
