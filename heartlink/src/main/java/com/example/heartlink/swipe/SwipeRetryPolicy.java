package com.example.heartlink.swipe;

import com.example.heartlink.common.error.ApiException;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Retries only PostgreSQL transaction failures that guarantee the transaction was aborted. */
public final class SwipeRetryPolicy {
    private SwipeRetryPolicy() {}

    public static boolean shouldRetry(Throwable failure) {
        if (failure == null) return false;

        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> pending = new ArrayDeque<>();
        pending.add(failure);
        boolean retryableStateFound = false;

        while (!pending.isEmpty()) {
            Throwable current = pending.removeFirst();
            if (!visited.add(current)) continue;
            if (current instanceof ApiException) return false;
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("23505".equals(state)) return false;
                if ("40P01".equals(state) || "55P03".equals(state) || "40001".equals(state)) {
                    retryableStateFound = true;
                }
                if (sql.getNextException() != null) pending.addLast(sql.getNextException());
            }
            if (current.getCause() != null) pending.addLast(current.getCause());
        }
        // Connection exceptions (08xxx) are intentionally excluded: commit may have succeeded
        // before the connection was lost, and idempotency keys are optional on this endpoint.
        return retryableStateFound;
    }
}
