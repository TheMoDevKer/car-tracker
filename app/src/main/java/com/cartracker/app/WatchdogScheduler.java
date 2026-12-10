package com.cartracker.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/**
 * (v1.10.24) Schedules the ACC watchdog job (see
 * WatchdogJobService): a persistent 15-minute periodic job that
 * restarts the tracker + CarLink services when they are down
 * while the car is on. Idempotent — calling it again when the job
 * is already scheduled is a no-op.
 *
 * Deliberately NO setRequiresCharging(true): the head unit's
 * charging-state reporting is unproven, and the job itself must
 * run so it can evaluate the plugged-in state and log it. The
 * plugged-in gate lives inside the job (WatchdogDecider), not in
 * the scheduler.
 */
public final class WatchdogScheduler {

    private static final String TAG = "Watchdog";

    /** Stable job id for the watchdog (must not collide). */
    public static final int WATCHDOG_JOB_ID = 1001;

    /** JobScheduler's minimum periodic interval. */
    private static final long PERIOD_MS = 15 * 60 * 1000L;

    private WatchdogScheduler() {
    }

    public static void ensureScheduled(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(
                    Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            for (JobInfo job : js.getAllPendingJobs()) {
                if (job != null && job.getId() == WATCHDOG_JOB_ID) {
                    return; // Already scheduled.
                }
            }
            JobInfo job = new JobInfo.Builder(WATCHDOG_JOB_ID,
                    new ComponentName(ctx, WatchdogJobService.class))
                    .setPeriodic(PERIOD_MS)
                    .setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build();
            int result = js.schedule(job);
            Log.i(TAG, "watchdog: ensureScheduled result=" + result);
        } catch (Exception e) {
            Log.i(TAG, "watchdog: schedule failed: "
                    + e.getClass().getSimpleName());
        }
    }
}
