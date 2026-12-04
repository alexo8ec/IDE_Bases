package com.nexodb.db;

import com.nexodb.util.SecretStore;
import java.util.Objects;

/** Per-task credentials encrypted by the operating-system account, separate from connection profiles. */
public final class ScheduledTaskSecrets {
    private static final String PREFIX="scheduled-task:";
    private final SecretStore store;
    public ScheduledTaskSecrets(SecretStore store){this.store=Objects.requireNonNull(store);}
    public static String secretId(String taskId){String value=Objects.toString(taskId,"").trim();if(value.isBlank())throw new IllegalArgumentException("La tarea no tiene identificador.");return PREFIX+value;}
    public static String destinationKey(String taskId){return taskId + ":destination";}
    public boolean supported(){return store.supported();}
    public boolean has(String taskId){return store.has(secretId(taskId)) || store.has(Objects.toString(taskId, "").trim());}
    /** Loads the task credential first, then the encrypted profile credential for older tasks. */
    public char[] load(String taskId)throws Exception{
        char[] task=store.load(secretId(taskId));
        if(task!=null)return task;
        String profile=Objects.toString(taskId, "").trim();
        return profile.isBlank()?null:store.load(profile);
    }
    public void save(String taskId,char[] password)throws Exception{store.save(secretId(taskId),password);}
    public void delete(String taskId){store.delete(secretId(taskId));}
}
