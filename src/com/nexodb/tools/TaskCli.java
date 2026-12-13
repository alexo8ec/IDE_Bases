package com.nexodb.tools;

import com.nexodb.db.ScheduledTasks.RunOutcome;
import com.nexodb.util.Json;
import java.io.PrintStream;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Headless access to tasks already reviewed and saved in AdisDB. */
final class TaskCli {
    private TaskCli() {}

    static int run(String[] args, PrintStream out, PrintStream err) {
        boolean list = args.length == 2 && "list".equals(args[1]);
        boolean run = args.length == 3 && "run".equals(args[1]) && !args[2].isBlank();
        if (!list && !run) {
            err.println("Uso: --cli task list | task run <id-de-tarea>");
            return 2;
        }
        if (!TaskRunnerMain.licensed()) {
            err.println(Json.stringify(Map.of("outcome", "LICENSE_REQUIRED")));
            return 3;
        }

        var startupIssue = new AtomicBoolean();
        try (var tasks = TaskRunnerMain.openTasks(message -> startupIssue.set(true))) {
            if (startupIssue.get()) {
                err.println(Json.stringify(Map.of("outcome", "TASKS_UNREADABLE")));
                return 1;
            }
            if (list) {
                var items = tasks.list().stream().map(task -> Map.of(
                        "id", task.id(), "name", task.name(), "kind", task.kind().name(),
                        "enabled", task.enabled(), "next", task.next().toString(),
                        "reviewRequired", tasks.requiresReview(task.id()))).toList();
                out.println(Json.stringify(Map.of("tasks", items)));
                return 0;
            }

            String id = args[2];
            try {
                var result = tasks.runWithResult(id).get(12, TimeUnit.HOURS);
                String outcome = result.outcome().name();
                var report = result.outcome() == RunOutcome.REVIEW_REQUIRED
                        ? Map.of("id", id, "outcome", outcome, "artifact", result.artifact(), "review", tasks.reviewNotice(id))
                        : Map.of("id", id, "outcome", outcome, "artifact", result.artifact());
                out.println(Json.stringify(report));
                return result.outcome() == RunOutcome.SUCCEEDED ? 0 : 1;
            } catch (TimeoutException timeout) {
                tasks.cancel(id);
                err.println(Json.stringify(Map.of("id", id, "outcome", "TIMEOUT")));
                return 4;
            } catch (InterruptedException interrupted) {
                tasks.cancel(id);
                Thread.currentThread().interrupt();
                err.println(Json.stringify(Map.of("id", id, "outcome", "INTERRUPTED")));
                return 4;
            } catch (ExecutionException error) {
                err.println(Json.stringify(Map.of("id", id, "outcome", "UNKNOWN")));
                return 1;
            }
        }
    }
}
