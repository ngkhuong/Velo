package com.velo.browser;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;

/**
 * (1.3.9) Looks for a new version twice a day while Velo is closed and tells the user in the notification bar.
 * Android runs it together with other jobs when there is a network and the battery is not low: one small request,
 * no service, no alarm that wakes the phone.
 */
public final class VeloUpdateJob extends JobService {

    private static final int JOB_ID = 1390;
    private static final long EVERY_MS = 12L * 3600L * 1000L;

    /** OTA updates are disabled in this personal build; cancel any previously scheduled job. */
    static void schedule(Context ctx) {
        cancel(ctx);
    }

    static void cancel(Context ctx) {
        if (ctx == null) {
            return;
        }
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) {
            return;
        }
        try {
            js.cancel(JOB_ID);
        } catch (RuntimeException e) {
            VeloLog.w("VeloUpdateJob", "cancel skipped", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        VeloApp.startedInBackground();
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancel(getApplicationContext());
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false; // the next period comes anyway
    }
}
