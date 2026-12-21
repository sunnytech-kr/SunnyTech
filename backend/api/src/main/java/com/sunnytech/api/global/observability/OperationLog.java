package com.sunnytech.api.global.observability;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class OperationLog {
  private record Sink(String trace, Consumer<String> writer) {}

  private static final ThreadLocal<Sink> CURRENT = new ThreadLocal<>();

  private OperationLog() {}

  static void begin(String trace, Consumer<String> writer) {
    CURRENT.set(new Sink(trace, writer));
  }

  static void end() {
    CURRENT.remove();
  }

  public enum Operation {
    BUY,
    REDEEM,
    FORECAST,
    ANALYSIS,
    RISK,
    SEARCH
  }

  public enum Outcome {
    COMMITTED,
    REPLAYED,
    REJECTED,
    FAILED,
    TIMEOUT,
    INVALID_RESPONSE,
    HTTP_ERROR,
    IO_ERROR,
    INTERRUPTED,
    SUCCESS
  }

  public static final class Timing {
    private final long start = System.nanoTime();
    private long lockNanos;

    public <T> T lockQuery(Supplier<T> query) {
      long before = System.nanoTime();
      try {
        return query.get();
      } finally {
        lockNanos += System.nanoTime() - before;
      }
    }

    public void finish(Operation op, Outcome result) {
      Sink sink = CURRENT.get();
      if (sink == null || op == null) return;
      boolean trade = op == Operation.BUY || op == Operation.REDEEM;
      long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
      String locks = trade ? ",\"lock_query_ms\":" + TimeUnit.NANOSECONDS.toMillis(lockNanos) : "";
      sink.writer()
          .accept(
              String.format(
                  java.util.Locale.ROOT,
                  """
{"event_id":"%s","trace_id":"%s","operation":"%s","outcome":"%s","duration_ms":%d%s}""",
                  UUID.randomUUID().toString().replace("-", ""),
                  sink.trace(),
                  op,
                  result,
                  elapsed,
                  locks));
    }
  }
}
