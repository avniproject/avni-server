package org.avni.server.service.abdm;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

// ABDM's jobs and its webhook worker run on these threads of their own. Spring's default scheduler has one thread, which
// every organisation's messaging and storage jobs share, so a long ABDM run there would hold them all up.
// Deliberately not a Spring bean of type TaskScheduler: one would become the default scheduler for every @Scheduled job.
// Stopped before the database pool, the entity manager factory and the transaction manager go (it depends on them), so
// stopped work can still note what it did.
// Switched by abdm.jobs.enabled, off unless a deployment turns it on: off, nothing is scheduled or run and no thread is
// started, so a server that is not meant to do ABDM's background work (a second one, a local one) does none of it.
@Component
@DependsOn({"dataSource", "entityManagerFactory", "transactionManager"})
public class AbdmScheduler {
    private static final Logger logger = LoggerFactory.getLogger(AbdmScheduler.class);
    public static final String THREAD_PREFIX = "abdm-";
    // Visit linking, consent upkeep, the webhook worker and one spare, so no one of them waits on another.
    private static final int THREADS = 4;
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    // On stopping, work is interrupted, not waited for, and given this long to note its outcome.
    static final int STOP_GRACE_SECONDS = 30;

    private final boolean enabled;
    private final ThreadPoolTaskScheduler scheduler;
    private final AtomicInteger scheduled = new AtomicInteger();
    private volatile boolean stopping;

    @Autowired
    public AbdmScheduler(@Value("${abdm.jobs.enabled:false}") boolean enabled) {
        this.enabled = enabled;
        logger.info("ABDM background jobs are {} (abdm.jobs.enabled)", enabled ? "on" : "off");
        if (!enabled) {
            scheduler = null;
            return;
        }
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(THREADS);
        scheduler.setThreadNamePrefix(THREAD_PREFIX);
        scheduler.setErrorHandler(t -> logger.error("ABDM scheduled work failed", t));
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(STOP_GRACE_SECONDS);
        scheduler.initialize();
    }

    public boolean enabled() {
        return enabled;
    }

    // A cron of "-" schedules nothing, as with @Scheduled.
    public void schedule(String cron, Runnable task) {
        if (!enabled || cron == null || Scheduled.CRON_DISABLED.equals(cron.trim())) return;
        scheduler.schedule(task, new CronTrigger(cron.trim(), ZONE));
        scheduled.incrementAndGet();
    }

    // Runs the work once, as soon as a thread is free.
    public void execute(Runnable task) {
        if (!enabled) return;
        try {
            scheduler.execute(task);
        } catch (TaskRejectedException e) {
            logger.warn("ABDM work not started: the ABDM threads are shut down");
        }
    }

    int scheduledCount() {
        return scheduled.get();
    }

    // Set before the threads are interrupted: work checks it with its own interrupt flag, which a pool may clear.
    public boolean toldToStop() {
        return stopping;
    }

    @PreDestroy
    public void shutdown() {
        stopping = true;
        if (scheduler != null) scheduler.shutdown();
    }
}
