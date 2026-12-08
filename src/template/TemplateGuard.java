package com.local.litereader.perf;

import java.io.InterruptedIOException;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Reuses an isolated reply only if neither the requester nor the reply changed its session. */
final class TemplateGuard {
    static final class State {
        final String session, protocol;
        State(String session, String protocol) {
            this.session = session;
            this.protocol = protocol;
        }
        boolean matches(State other) {
            return other != null && Objects.equals(session, other.session)
                    && Objects.equals(protocol, other.protocol);
        }
    }
    static final class Result<T> {
        final State responseState;
        final T data;
        Result(State responseState, T data) {
            this.responseState = responseState;
            this.data = data;
        }
    }
    private static void active(BooleanSupplier stillOpen) throws InterruptedIOException {
        if (!stillOpen.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Reader closed");
        }
    }
    static <T> T take(State sent, Future<Result<T>> ahead, Supplier<State> current,
                      BooleanSupplier stillOpen) throws InterruptedIOException {
        active(stillOpen);
        if (ahead == null || !sent.matches(current.get())) return null;
        try {
            Result<T> reply = ahead.get();
            active(stillOpen);
            return reply != null && sent.matches(reply.responseState) && sent.matches(current.get())
                    ? reply.data : null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Reader closed");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Error) throw (Error) failed.getCause();
        } catch (CancellationException ignored) {
            // A closed reader must not fall back to another network request.
        }
        active(stillOpen);
        return null;
    }
}
