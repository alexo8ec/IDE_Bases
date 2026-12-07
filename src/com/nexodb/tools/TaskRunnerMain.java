package com.nexodb.tools;

import com.nexodb.db.ScheduledTasks;
import com.nexodb.db.ScheduledTaskSecrets;
import com.nexodb.licensing.LicenseManager;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.util.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;

/** Headless, one-shot entry point used by the operating-system scheduler. */
public final class TaskRunnerMain {
    private TaskRunnerMain(){}
    public static void main(String[] args){int result=run(args);if(result!=0)System.exit(result);}
    public static int run(String[] args) {
        if (args.length > 0 && !Arrays.asList(args).contains("--run-due")) {
            System.err.println("Uso: AdisDB Tasks --run-due");
            return 2;
        }
        I18n.initialize(AppSettings.get("language", "es"));
        if (!licensed()) {
            System.err.println("La prueba terminó o la licencia no es válida. Abre AdisDB para activar una licencia.");
            return 3;
        }
        try (var tasks = openTasks(System.out::println)) {
            int due = tasks.runDue();
            if (!tasks.awaitIdle(Duration.ofHours(12))) {
                System.err.println("Las tareas no terminaron dentro del límite externo.");
                return 4;
            }
            System.out.println("AdisDB: " + due + " tarea(s) revisadas.");
            return 0;
        } catch (Exception error) {
            Throwable cause = error;
            while (cause.getCause() != null) cause = cause.getCause();
            System.err.println("AdisDB Tasks: " + Objects.toString(cause.getMessage(), cause.toString()));
            return 1;
        }
    }

    static ScheduledTasks openTasks(Consumer<String> notice) {
        var profiles = new HashMap<String, ConnectionProfile>();
        for (ConnectionProfile profile : new ProfileStore().load()) profiles.put(profile.id(), profile);
        var secrets = new ScheduledTaskSecrets(new SecretStore());
        Path file = AppSettings.file().resolveSibling("scheduled-tasks.properties");
        var tasks = new ScheduledTasks(file, profiles::get, secrets::load, notice, false);
        tasks.setLicenseCheck(TaskRunnerMain::licensed);
        return tasks;
    }
    static boolean licensed(){try{LicenseManager manager=LicenseManager.configured();Instant now=Instant.now();try{var license=manager.installed(now);manager.record(license,now);return true;}catch(Exception ignored){return manager.trial(now).active();}}catch(Exception error){return false;}}
}
