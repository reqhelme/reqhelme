package io.github.reqhelme.client.internal;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;

/** Default async executor: one virtual thread per task. Concurrency is bounded by admission, not here. */
enum VirtualThreadExecutor implements Executor {
    INSTANCE;

    private final ThreadFactory factory = Thread.ofVirtual().name("reqhelme-async-", 0).factory();

    @Override
    public void execute(Runnable command) {
        factory.newThread(command).start();
    }
}
