package codes.kooper.blockify;

import java.util.UUID;

/**
 * Runs the next overlay batch on the same mine lane, after the current task returns.
 */
@FunctionalInterface
public interface BatchScheduler {
    void schedule(UUID owner, Runnable batch);
}
