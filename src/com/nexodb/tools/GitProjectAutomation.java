package com.nexodb.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Safe, reviewable project assets for Git workflows. Nothing here commits or pushes. */
public final class GitProjectAutomation {
    public record Finding(Path path, int line, String reason) {}
    private static final List<Pattern> SECRET_PATTERNS = List.of(
        Pattern.compile("gh[pousr]_[A-Za-z0-9_]{20,}"), Pattern.compile("github_pat_[A-Za-z0-9_]{20,}"),
        Pattern.compile("AKIA[0-9A-Z]{16}"), Pattern.compile("-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----"),
        Pattern.compile("(?i)(password|passwd|secret|api[_-]?key|access[_-]?token)\\s*[:=]\\s*['\\\"]?[^'\\\"\\s]{6,}"),
        Pattern.compile("(?i)jdbc:[^\\s;]+:[^\\s;]+//[^\\s;]+:[^\\s;]+@"));
    private GitProjectAutomation() {}
    public static String gitignore() { return "# AdisDB: archivos locales y secretos\n.adisdb/\n*.local\n*.secret\n*.secrets\n*.env\n*.env.*\n.idea/\n.vscode/\n.DS_Store\nThumbs.db\n*.bak\n*.tmp\n*.log\n"; }
    public static String gitattributes() { return "# AdisDB: texto estable y archivos grandes explícitos\n*.sql text eol=lf\n*.md text eol=lf\n*.json text eol=lf\n*.yml text eol=lf\n*.bak binary\n*.zip filter=lfs diff=lfs merge=lfs -text\n*.db filter=lfs diff=lfs merge=lfs -text\n"; }
    public static String ciWorkflow() { return "name: AdisDB\n\non:\n  push:\n  pull_request:\n\njobs:\n  validar-proyecto:\n    runs-on: ubuntu-latest\n    env:\n      ADISDB_DB_URL: ${{ secrets.ADISDB_DB_URL }}\n      ADISDB_DB_USER: ${{ secrets.ADISDB_DB_USER }}\n      ADISDB_DB_PASSWORD: ${{ secrets.ADISDB_DB_PASSWORD }}\n    steps:\n      - uses: actions/checkout@v4\n      - name: Revisar espacios y secretos\n        shell: bash\n        run: |\n          git diff --check\n          if grep -RInE 'gh[pousr]_|github_pat_|BEGIN .*PRIVATE KEY|password[[:space:]]*=' --exclude-dir=.git .; then\n            echo 'Se detectó un posible secreto. Revisa el cambio antes de fusionar.'\n            exit 1\n          fi\n      - name: Verificar archivos SQL\n        shell: bash\n        run: find . -type f -name '*.sql' -print | sort\n"; }
    public static String engineTemplate(String engine) { return "# Plantilla AdisDB · " + Objects.toString(engine, "SQL Server").trim() + "\n\nEstructura sugerida para cambios revisables:\n- adisdb.yml         Motor, esquema y políticas del proyecto\n- schema/            Tablas, vistas, índices, rutinas y tipos\n- migrations/        Cambios versionados (up, down, verify, metadata)\n- seeds/             Datos iniciales por ambiente\n- snapshots/         Inventarios seguros del catálogo\n- reports/           Reportes de diferencias\n- tests/             Pruebas SQL revisables\n- environments/      Configuración sin credenciales\n\nCada script debe ser idempotente cuando el motor lo permita y revisarse antes del commit.\n"; }
    public static String snapshot(String projectName, List<String> files, String branch) { StringBuilder json=new StringBuilder("{\n  \"format\": \"adisdb-workspace-snapshot/v1\",\n");json.append("  \"project\": \"").append(escape(projectName)).append("\",\n  \"branch\": \"").append(escape(branch)).append("\",\n  \"createdAt\": \"").append(java.time.Instant.now()).append("\",\n  \"files\": [\n");for(int i=0;i<files.size();i++)json.append("    \"").append(escape(files.get(i))).append("\"").append(i+1==files.size()?"\n":",\n");return json.append("  ]\n}\n").toString(); }
    public static List<Finding> scan(Path root) throws IOException { List<Finding> findings=new ArrayList<>();try(Stream<Path> stream=Files.walk(root,20)){stream.filter(Files::isRegularFile).filter(path->!path.normalize().startsWith(root.resolve(".git").normalize())).filter(GitProjectAutomation::isText).forEach(path->{try{int number=0;for(String line:Files.readAllLines(path,StandardCharsets.UTF_8)){number++;for(Pattern pattern:SECRET_PATTERNS)if(pattern.matcher(line).find()){findings.add(new Finding(root.relativize(path),number,"Posible secreto detectado"));break;}}}catch(Exception ignored){}});}return List.copyOf(findings); }
    private static boolean isText(Path p){String n=p.getFileName().toString().toLowerCase(Locale.ROOT);return n.endsWith(".sql")||n.endsWith(".md")||n.endsWith(".json")||n.endsWith(".yml")||n.endsWith(".yaml")||n.endsWith(".properties")||n.equals(".gitignore")||n.equals(".gitattributes");}
    private static String escape(String value){return Objects.toString(value,"").replace("\\","\\\\").replace("\"","\\\"");}
}
