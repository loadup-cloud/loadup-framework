/*
 * Copyright (C) 2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.loadup.components.task;

import io.github.loadup.commons.log.LogUtil;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;

/** Background worker that claims and executes due tasks. */
public class TaskWorker implements SmartLifecycle {

    private final TaskDispatcher dispatcher;
    private final TaskProperties properties;
    private volatile ScheduledExecutorService executor;

    public TaskWorker(TaskDispatcher dispatcher, TaskProperties properties) {
        if (dispatcher == null || properties == null) {
            throw new IllegalArgumentException("Task worker requires a dispatcher and settings");
        }
        this.dispatcher = dispatcher;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        if (isRunning() || !isAutoStartup()) {
            return;
        }
        dispatcher.resume();
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "loadup-task");
            thread.setDaemon(true);
            return thread;
        });
        var owner = executor;
        owner.execute(() -> poll(owner, true));
    }

    private void poll(ScheduledExecutorService owner, boolean first) {
        if (owner != executor || owner.isShutdown()) {
            return;
        }
        // Delivery is asynchronous. Use activity since the previous wake-up, not the submission result.
        boolean busy = dispatcher.consumeActivity();
        try {
            dispatcher.poll();
        } catch (RuntimeException failure) {
            LogUtil.error(
                    TaskWorker.class,
                    "Task poll failed errorType={}",
                    failure.getClass().getSimpleName());
        }
        synchronized (this) {
            if (owner != executor || owner.isShutdown()) {
                return;
            }
            long delay = properties.getPollInterval().toMillis();
            if (!first && !busy && properties.getIdlePollInterval() != null) {
                delay = Math.max(delay, properties.getIdlePollInterval().toMillis());
            }
            owner.schedule(() -> poll(owner, false), delay, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            dispatcher.stop();
        }
        executor = null;
    }

    @Override
    public boolean isRunning() {
        return executor != null && !executor.isShutdown();
    }

    @Override
    public boolean isAutoStartup() {
        return properties.isWorkerEnabled()
                && properties.getTrigger() == TaskProperties.Trigger.LOCAL
                && dispatcher.hasHandlers();
    }
}
