package com.nexodb.tools;

import java.nio.file.*;
import java.util.List;

public final class GitProjectAutomationTest {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("adisdb-git-automation-");
        Files.writeString(root.resolve("consulta.sql"),"SELECT 1;\n");
        Files.writeString(root.resolve("secreto.sql"),"-- password=super-secreto\n");
        if(!GitProjectAutomation.gitignore().contains("*.env"))throw new AssertionError("gitignore template missing");
        if(!GitProjectAutomation.gitattributes().contains("filter=lfs"))throw new AssertionError("LFS attributes missing");
        if(!GitProjectAutomation.ciWorkflow().contains("secrets.ADISDB_DB_URL"))throw new AssertionError("CI secret contract missing");
        if(GitProjectAutomation.scan(root).isEmpty())throw new AssertionError("Secret scanner missed a test secret");
        String snapshot=GitProjectAutomation.snapshot("demo",List.of("consulta.sql"),"main");
        if(!snapshot.contains("workspace-snapshot/v1")||!snapshot.contains("consulta.sql"))throw new AssertionError("Snapshot is incomplete");
        System.out.println("GitProjectAutomationTest: OK");
    }
}
