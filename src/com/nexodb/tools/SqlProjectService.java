package com.nexodb.tools;

import com.nexodb.util.AtomicProperties;
import com.nexodb.util.SqlFiles;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Safe local SQL project and Git adapter. It never executes SQL or stores Git credentials. */
public final class SqlProjectService {
    public static final String DESCRIPTOR=".adisdb-project.properties";
    public record Entry(Path relative,boolean directory,String gitStatus){}
    public record GitResult(int exitCode,String output){public boolean ok(){return exitCode==0;}}
    public record GitCommit(String hash,String shortHash,List<String> parents,String refs,String author,String date,String subject){}
    public record GitGraphLine(String graph,GitCommit commit){}
    public record GitFileChange(String status,String path,long additions,long deletions){}
    public record GithubConnection(boolean authenticated,String account,String host,String method,String protocol){}
    private final Path root;

    private SqlProjectService(Path root){this.root=root.toAbsolutePath().normalize();}
    public static SqlProjectService create(Path root,String name)throws IOException{
        Path normalized=root.toAbsolutePath().normalize();Files.createDirectories(normalized);Properties values=new Properties();values.setProperty("version","1");values.setProperty("name",name==null||name.isBlank()?normalized.getFileName().toString():name.trim());AtomicProperties.write(normalized.resolve(DESCRIPTOR),values);return new SqlProjectService(normalized);
    }
    public static SqlProjectService open(Path root)throws IOException{Path normalized=root.toAbsolutePath().normalize();if(!Files.isDirectory(normalized))throw new IOException("La carpeta del proyecto no existe.");return new SqlProjectService(normalized);}
    /** Clona un repositorio Git en una carpeta elegida por el usuario. */
    public static SqlProjectService cloneRepository(Path target,String url)throws IOException{
        Path normalized=target.toAbsolutePath().normalize();String remote=safeRemote(url);
        if(normalized.getParent()==null)throw new IOException("Selecciona una carpeta válida para clonar el repositorio.");
        if(Files.exists(normalized)){
            try(Stream<Path> children=Files.list(normalized)){if(children.findAny().isPresent())throw new IOException("La carpeta destino debe estar vacía.");}
        }else Files.createDirectories(normalized);
        GitResult result=runGit(List.of("clone",remote,normalized.toString()),normalized.getParent(),Duration.ofMinutes(5));
        if(!result.ok())throw new IOException(result.output().isBlank()?"No se pudo clonar el repositorio Git.":result.output());
        return open(normalized);
    }
    public Path root(){return root;}
    public String name(){try{Properties values=AtomicProperties.read(root.resolve(DESCRIPTOR));return values.getProperty("name",root.getFileName().toString());}catch(IOException error){return root.getFileName().toString();}}

    public List<Entry> entries()throws IOException{
        Map<String,String> states=gitStatuses();List<Entry> entries=new ArrayList<>();
        try(Stream<Path> stream=Files.walk(root,20)){stream.filter(path->!path.equals(root)).filter(path->!insideGit(path)).filter(path->Files.isDirectory(path)||Files.isRegularFile(path)&&isProjectFile(path)).limit(20_000).forEach(path->{Path relative=root.relativize(path);entries.add(new Entry(relative,Files.isDirectory(path),states.getOrDefault(portable(relative),"")));});}
        entries.sort(Comparator.comparing(Entry::directory).reversed().thenComparing(entry->portable(entry.relative()),String.CASE_INSENSITIVE_ORDER));return List.copyOf(entries);
    }
    public SqlFiles.Loaded read(Path relative)throws IOException{return SqlFiles.read(resolveSql(relative,false));}
    public String readProjectFile(Path relative)throws IOException{return Files.readString(resolveProjectFile(relative,false),StandardCharsets.UTF_8);}
    /** Reads a text project file from a committed Git revision without changing the worktree. */
    public String readFileAtRevision(String revision,Path relative)throws IOException{
        String safeRevision=safeRevision(revision);String safePath=safeGitPath(relative);GitResult result=git(List.of("show",safeRevision+":"+safePath));
        if(!result.ok())throw new IOException(result.output().isBlank()?"El archivo no existe en esa revisión.":result.output());
        return result.output();
    }
    /** Lists project files in a committed Git revision, without including Git internals. */
    public List<Path> filesAtRevision(String revision,String directory)throws IOException{
        String safeRevision=safeRevision(revision),prefix=Objects.toString(directory,"").replace('\\','/').trim();
        if(prefix.isBlank()||prefix.startsWith("/")||prefix.contains("..")||prefix.indexOf('\n')>=0||prefix.indexOf('\r')>=0)throw new IOException("Prefijo de proyecto no válido.");
        GitResult result=git(List.of("ls-tree","-r","--name-only",safeRevision,"--",prefix));if(!result.ok())throw new IOException(result.output());
        List<Path> files=new ArrayList<>();for(String line:result.output().split("\\R")){String value=line.trim();if(!value.isBlank()&&!value.startsWith(".git/"))files.add(Path.of(value));}return List.copyOf(files);
    }
    public String write(Path relative,String text)throws IOException{Path target=resolveSql(relative,true);Files.createDirectories(target.getParent());return SqlFiles.write(target,text);}
    public String writeProjectFile(Path relative,String text)throws IOException{Path target=resolveProjectFile(relative,true);Files.createDirectories(target.getParent());Files.writeString(target,Objects.toString(text,""),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE);return SqlFiles.diskHash(target);}
    public Path createFolder(Path relative)throws IOException{Path target=resolve(relative,true);Files.createDirectories(target);return root.relativize(target);}
    public Path createSql(Path relative)throws IOException{Path target=SqlFiles.withExtension(resolve(relative,true));if(Files.exists(target))throw new FileAlreadyExistsException(target.toString());Files.createDirectories(target.getParent());SqlFiles.write(target,"-- "+target.getFileName()+"\n");return root.relativize(target);}
    public Path rename(Path relative,String newName)throws IOException{
        Path source=resolve(relative,false);if(newName==null||newName.isBlank()||newName.contains("/")||newName.contains("\\"))throw new IOException("Escribe un nombre sin rutas.");Path replacement=Files.isDirectory(source)?Path.of(newName.trim()):(isSql(source)?SqlFiles.withExtension(Path.of(newName.trim())).getFileName():Path.of(newName.trim()).getFileName());Path target=source.resolveSibling(replacement).normalize();requireInside(target);if(Files.exists(target))throw new FileAlreadyExistsException(target.toString());Files.move(source,target);return root.relativize(target);
    }
    public void delete(Path relative)throws IOException{Path target=resolve(relative,false);if(Files.isDirectory(target)){try(Stream<Path> children=Files.list(target)){if(children.findAny().isPresent())throw new IOException("La carpeta no está vacía.");}}Files.delete(target);}
    public boolean gitAvailable(){try{return runGit(List.of("--version"),root,Duration.ofSeconds(5)).ok();}catch(Exception error){return false;}}
    public boolean gitLfsAvailable(){try{return runGit(List.of("lfs","version"),root,Duration.ofSeconds(8)).ok();}catch(Exception error){return false;}}
    /** Enables Git LFS only after an explicit user action; it never uploads files. */
    public GitResult configureGitLfs() throws IOException { if(!gitLfsAvailable())return new GitResult(127,"Git LFS no está instalado. Instálalo y vuelve a intentarlo."); GitResult init=runGit(List.of("lfs","install","--local"),root,Duration.ofSeconds(20));if(!init.ok())return init;GitResult zip=runGit(List.of("lfs","track","*.zip","*.db","*.bak"),root,Duration.ofSeconds(20));return zip; }
    public boolean isGitRepository(){return Files.exists(root.resolve(".git"));}
    public GitResult initGit()throws IOException{return runGit(List.of("init"),root,Duration.ofSeconds(20));}
    public String branch(){if(!isGitRepository())return "";try{GitResult result=git(List.of("branch","--show-current"));return result.ok()?result.output().trim():"";}catch(IOException error){return "";}}
    public Map<String,String> gitStatuses(){
        if(!isGitRepository())return Map.of();try{GitResult result=git(List.of("status","--porcelain=v1","--untracked-files=all"));if(!result.ok())return Map.of();Map<String,String> states=new LinkedHashMap<>();for(String line:result.output().split("\\R")){if(line.length()<4)continue;String state=line.substring(0,2).trim();String path=line.substring(3).trim();int arrow=path.indexOf(" -> ");if(arrow>=0)path=path.substring(arrow+4);states.put(path.replace('\\','/'),state.isBlank()?"?":state);}return Map.copyOf(states);}catch(IOException error){return Map.of();}
    }
    public GitResult stage(Path relative)throws IOException{return git(List.of("add","--",portable(root.relativize(resolve(relative,false)))));}
    public GitResult unstage(Path relative)throws IOException{return git(List.of("restore","--staged","--",portable(root.relativize(resolve(relative,false)))));}
    public GitResult stageAll()throws IOException{return git(List.of("add","--all","--","."));}
    public GitResult commit(String message)throws IOException{if(message==null||message.isBlank())throw new IOException("Escribe un mensaje para el commit.");return git(List.of("commit","-m",message.trim()));}
    public GitResult configureIdentity(String name,String email)throws IOException{if(name==null||name.isBlank()||email==null||email.isBlank())throw new IOException("Nombre y correo Git son obligatorios.");GitResult first=git(List.of("config","user.name",name.trim()));return first.ok()?git(List.of("config","user.email",email.trim())):first;}
    public String remoteUrl(){if(!isGitRepository())return "";try{GitResult result=git(List.of("remote","get-url","origin"));return result.ok()?result.output().trim():"";}catch(IOException error){return "";}}
    public GitResult configureRemote(String url,String branch)throws IOException{String remote=safeRemote(url),target=safeBranch(branch);GitResult configured=remoteUrl().isBlank()?git(List.of("remote","add","origin",remote)):git(List.of("remote","set-url","origin",remote));if(!configured.ok())return configured;return git(List.of("branch","-M",target));}
    public GitResult pull()throws IOException{return gitNetwork(List.of("pull","--ff-only","origin",requiredBranch()));}
    public GitResult push()throws IOException{return gitNetwork(List.of("push","--set-upstream","origin",requiredBranch()));}
    public GitResult sync()throws IOException{String current=requiredBranch();GitResult exists=gitNetwork(List.of("ls-remote","--exit-code","--heads","origin","refs/heads/"+current));if(!exists.ok())return push();GitResult pulled=gitNetwork(List.of("pull","--ff-only","origin",current));return pulled.ok()?push():pulled;}
    /** Actualiza referencias remotas sin modificar la rama ni el árbol de trabajo. */
    public GitResult fetch()throws IOException{return gitNetwork(List.of("fetch","--prune","origin"));}
    public GitResult stashSave(String message)throws IOException{
        String note=Objects.toString(message,"").trim();
        return git(List.of("stash","push","--include-untracked","-m",note.isBlank()?"AdisDB":note));
    }
    public GitResult stashPop()throws IOException{return git(List.of("stash","pop"));}
    public List<String> stashes()throws IOException{
        GitResult result=git(List.of("stash","list"));if(!result.ok())throw new IOException(result.output());
        return Arrays.stream(result.output().split("\\R")).map(String::trim).filter(value->!value.isBlank()).toList();
    }
    public GitResult createBranch(String name,boolean checkout)throws IOException{
        String target=safeBranch(name);return git(checkout?List.of("switch","-c",target):List.of("branch",target));
    }
    public GitResult checkoutBranch(String name)throws IOException{return git(List.of("switch",safeBranch(name)));}
    public GitResult deleteBranch(String name)throws IOException{return git(List.of("branch","-d",safeBranch(name)));}
    /** Lista ramas locales y remotas, sin incluir el puntero simbólico origin/HEAD. */
    public List<String> branches()throws IOException{
        GitResult result=git(List.of("branch","--all","--no-color"));if(!result.ok())throw new IOException(result.output());
        LinkedHashSet<String> values=new LinkedHashSet<>();
        for(String raw:result.output().split("\\R")){String value=raw.replaceFirst("^\\s*[*+]\\s*","").trim();if(value.isBlank()||value.contains("->"))continue;if(value.startsWith("remotes/"))value=value.substring("remotes/".length());if(value.startsWith("origin/"))value=value.substring("origin/".length());if(!value.isBlank())values.add(value);}
        String current=branch();if(!current.isBlank())values.add(current);return List.copyOf(values);
    }
    /** Vista previa de lo que una rama aportaría, sin hacer checkout ni fusionarla. */
    public String mergePreview(String branch)throws IOException{String target=safeBranch(branch);GitResult result=git(List.of("diff","--no-ext-diff","--color=never","HEAD..."+target));if(!result.ok())throw new IOException(result.output());return result.output();}
    /** Fusiona mediante un commit explícito; si hay conflictos Git conserva el estado para resolverlo visualmente. */
    public GitResult merge(String branch)throws IOException{return git(List.of("merge","--no-ff",safeBranch(branch)));}
    public boolean mergeInProgress(){return Files.isRegularFile(root.resolve(".git").resolve("MERGE_HEAD"));}
    public GitResult abortMerge()throws IOException{return git(List.of("merge","--abort"));}
    public List<String> conflictPaths()throws IOException{GitResult result=git(List.of("diff","--name-only","--diff-filter=U"));if(!result.ok())throw new IOException(result.output());return Arrays.stream(result.output().split("\\R")).map(String::trim).filter(value->!value.isBlank()).map(value->value.replace('\\','/')).toList();}
    public String conflictText(Path relative)throws IOException{Path target=resolveSql(relative,false);return Files.readString(target,StandardCharsets.UTF_8);}
    /** Guarda el texto editado y lo marca resuelto; nunca ejecuta SQL. */
    public GitResult resolveConflict(Path relative,String text)throws IOException{Path target=resolveSql(relative,false);Files.writeString(target,Objects.toString(text,""),StandardCharsets.UTF_8,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE);return stage(relative);}
    /** Returns true only when GitHub has an authenticated account, not merely
     * when the gh executable is installed. */
    public boolean githubLoginAvailable(){
        return githubConnection().authenticated();
    }
    /** Detects the system CLI and the user-local location used by the in-app installer. */
    public boolean githubCliAvailable(){try{return runCommand(githubCli(List.of("--version")),root,Duration.ofSeconds(8)).ok();}catch(Exception error){return false;}}
    /** Installs GitHub CLI without opening an installer window. On Windows this
     * uses WinGet in user scope; the rest of Git remains untouched. */
    public GitResult installGithubCli()throws IOException{
        if(githubCliAvailable())return new GitResult(0,"GitHub CLI ya está disponible en AdisDB.");
        if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win"))
            return new GitResult(127,"La instalación silenciosa integrada está disponible en Windows. Instala GitHub CLI para tu sistema y vuelve a abrir AdisDB.");
        GitResult winget=runCommand(List.of("winget","--version"),root,Duration.ofSeconds(8));
        if(!winget.ok())return new GitResult(127,"WinGet no está disponible. Instala GitHub CLI una vez o usa Configurar repositorio existente; AdisDB conservará la cuenta y el remoto.");
        GitResult installed=runCommand(List.of("winget","install","--id","GitHub.cli","--exact","--scope","user","--silent","--accept-source-agreements","--accept-package-agreements"),root,Duration.ofMinutes(5));
        if(githubCliAvailable())return new GitResult(0,"GitHub CLI quedó instalado y listo para usar.");
        // WinGet devuelve texto de consola (licencias, descargas y avisos) que
        // no debe terminar en la barra de estado. En algunos equipos también
        // devuelve un código distinto de cero cuando el paquete ya estaba
        // instalado y no hay una actualización disponible.
        String output=Objects.toString(installed.output(),"");
        String lower=output.toLowerCase(Locale.ROOT);
        if(alreadyInstalledMessage(output)) {
            if(githubCliAvailable()) return new GitResult(0,"GitHub CLI ya está instalado y listo para usar.");
            return new GitResult(127,"WinGet indica que GitHub CLI ya está instalado, pero AdisDB no encontró gh.exe. Reinicia AdisDB o revisa la instalación de GitHub CLI.");
        }
        String detail=output.lines().map(String::trim).filter(line->!line.isBlank()).reduce((first,last)->last).orElse("WinGet no completó la instalación.");
        return new GitResult(installed.exitCode(),"No se pudo preparar GitHub CLI. "+detail);
    }
    public GitResult githubLogin()throws IOException{return githubLogin(code -> {});}
    /** Starts the browser/device flow and reports the one-time code to the UI. */
    public GitResult githubLogin(Consumer<String> deviceCode)throws IOException{
        if(!githubCliAvailable())return new GitResult(127,"GitHub CLI no está disponible. Instálala y vuelve a abrir AdisDB.");
        List<String> command=githubCli(List.of("auth","login","--web","--git-protocol","https","--hostname","github.com"));
        ProcessBuilder builder=new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT","0");
        Process process;
        try{process=builder.start();}catch(IOException error){return new GitResult(127,"No se encontró GitHub CLI en el equipo.");}
        StringBuilder output=new StringBuilder();AtomicBoolean confirmed=new AtomicBoolean();
        Thread reader=new Thread(()->{
            Pattern pattern=Pattern.compile("\\b([A-Za-z0-9]{4,8}-[A-Za-z0-9]{4,8})\\b");
            try(BufferedReader input=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))){
                String line;
                while((line=input.readLine())!=null){
                    synchronized(output){output.append(line).append(System.lineSeparator());}
                    Matcher matcher=pattern.matcher(line);
                    if(!confirmed.get()&&matcher.find()){
                        confirmed.set(true);
                        try{deviceCode.accept(matcher.group(1));}catch(Exception ignored){}
                        try(OutputStream stream=process.getOutputStream()){stream.write('\n');stream.flush();}catch(IOException ignored){}
                    }
                }
            }catch(IOException ignored){}
        },"adisdb-github-login");
        reader.setDaemon(true);reader.start();
        try{
            if(!process.waitFor(Duration.ofMinutes(10).toMillis(),TimeUnit.MILLISECONDS)){
                process.destroy();if(!process.waitFor(2,TimeUnit.SECONDS))process.destroyForcibly();
                return new GitResult(124,"La autenticación de GitHub superó el tiempo límite. Puedes intentarlo nuevamente.");
            }
            reader.join(2_000);
        }catch(InterruptedException error){Thread.currentThread().interrupt();process.destroyForcibly();return new GitResult(130,"Autenticación de GitHub interrumpida.");}
        if(process.exitValue()==0)return new GitResult(0,"Autenticación de GitHub completada en AdisDB.");
        return new GitResult(process.exitValue(),"No se pudo completar la autenticación de GitHub. Verifica el código en el navegador e inténtalo de nuevo.");
    }
    /** Creates a GitHub repository from this already initialized SQL project. */
    public GitResult githubCreateRepository(String name,String visibility,String description,boolean push)throws IOException{
        if(!isGitRepository())throw new IOException("Inicializa Git en el proyecto antes de crear el repositorio remoto.");
        if(!githubLoginAvailable())return new GitResult(401,"La cuenta GitHub no está autenticada. Pulsa «Conectar GitHub…» y completa el inicio de sesión en el navegador.");
        String repository=Objects.toString(name,"").trim();if(repository.isBlank()||!repository.matches("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)?"))throw new IOException("El nombre del repositorio no es válido.");
        String mode=Objects.toString(visibility,"private").trim().toLowerCase(Locale.ROOT);if(!Set.of("public","private","internal").contains(mode))mode="private";
        // GitHub CLI requiere el ejecutable "gh" delante de la suborden "repo create".
        // Sin él Windows intentaba lanzar un programa llamado "repo" y devolvía
        // "No se encontró repo en el equipo" aunque la cuenta ya estuviera autenticada.
        List<String> command=new ArrayList<>(List.of("gh","repo","create",repository,"--"+mode,"--source",root.toString(),"--remote","origin"));
        if(description!=null&&!description.isBlank())command.addAll(List.of("--description",description.trim()));if(push)command.add("--push");
        return runCommand(withGithubCli(command.subList(1,command.size())),root,Duration.ofMinutes(5));
    }
    public static GitResult configureGlobalIdentity(String name,String email)throws IOException{
        if(name==null||name.isBlank()||email==null||email.isBlank())throw new IOException("Nombre y correo Git son obligatorios.");
        GitResult first=runCommand(List.of("git","config","--global","user.name",name.trim()),Path.of("."),Duration.ofSeconds(10));
        return first.ok()?runCommand(List.of("git","config","--global","user.email",email.trim()),Path.of("."),Duration.ofSeconds(10)):first;
    }
    public GithubConnection githubConnection(){
        if(!githubCliAvailable())return new GithubConnection(false,"","github.com","GitHub CLI no disponible","");
        try{
            GitResult result=runCommand(githubCli(List.of("auth","status","--hostname","github.com")),root,Duration.ofSeconds(15));
            String output=Objects.toString(result.output(),"");
            if(!result.ok())return new GithubConnection(false,"","github.com","GitHub CLI","https");
            String account="";
            String protocol="https";
            for(String line:output.split("\\R")){
                String lower=line.toLowerCase(Locale.ROOT);
                int accountIndex=lower.indexOf(" account ");
                if(accountIndex>=0){String value=line.substring(accountIndex+9).trim();account=value.split("[ (]",2)[0].trim();}
                int protocolIndex=lower.indexOf("git operations protocol");
                if(protocolIndex>=0&&line.contains(":"))protocol=line.substring(line.indexOf(':')+1).trim();
            }
            String method=output.toLowerCase(Locale.ROOT).contains("keyring")?"GitHub CLI · almacén seguro":"GitHub CLI";
            return new GithubConnection(true,account,"github.com",method,protocol.isBlank()?"https":protocol);
        }catch(Exception error){return new GithubConnection(false,"","github.com","GitHub CLI","");}
    }
    public String githubAccounts(){
        GithubConnection connection=githubConnection();
        return connection.authenticated()
                ? (connection.account().isBlank()?"Cuenta GitHub autenticada":connection.account()+" · "+connection.method())
                : "No se encontró una cuenta GitHub autenticada.";
    }
    public String githubConnectionSummary(){
        GithubConnection connection=githubConnection();
        if(!connection.authenticated())return "Estado: No conectado\nServidor: github.com\nMétodo: "+connection.method()+"\n\nPulsa «Conectar GitHub…» para iniciar sesión.";
        return "Estado: Conectado\nCuenta: "+(connection.account().isBlank()?"Cuenta autenticada":connection.account())
                +"\nServidor: "+connection.host()+"\nMétodo: "+connection.method()+"\nProtocolo Git: "+connection.protocol();
    }
    public String diff(Path relative)throws IOException{
        Path target=resolveSql(relative,false);String path=portable(root.relativize(target));GitResult work=git(List.of("diff","--no-ext-diff","--color=never","--",path)),staged=git(List.of("diff","--cached","--no-ext-diff","--color=never","--",path));String text=(staged.output()+System.lineSeparator()+work.output()).trim();if(text.isBlank()&&gitStatuses().containsKey(path))text="Archivo sin seguimiento: "+path+"\n\n"+Files.readString(target);return text;
    }
    public String history(Path relative)throws IOException{List<String> command=new ArrayList<>(List.of("log","--max-count=100","--date=iso-local","--pretty=format:%h  %ad  %an%n    %s"));if(relative!=null){command.add("--");command.add(portable(root.relativize(resolve(relative,false))));}GitResult result=git(command);return result.output();}
    public List<GitGraphLine> historyGraph(Path relative)throws IOException{
        List<String> command=new ArrayList<>(List.of("log","--graph"));
        if(relative==null)command.add("--all");else command.add("--follow");
        command.addAll(List.of("--decorate=short","--max-count=250","--date=iso-strict","--pretty=format:%x1e%H%x1f%h%x1f%P%x1f%D%x1f%an%x1f%ad%x1f%s"));
        if(relative!=null){command.add("--");command.add(safeGitPath(relative));}
        GitResult result=git(command);if(!result.ok())throw new IOException(result.output());List<GitGraphLine> lines=new ArrayList<>();
        for(String line:result.output().split("\\R",-1)){int marker=line.indexOf('\u001e');if(marker<0){if(!line.isBlank())lines.add(new GitGraphLine(line,null));continue;}String[] fields=line.substring(marker+1).split("\\x1f",7);if(fields.length<7)continue;List<String> parents=fields[2].isBlank()?List.of():List.of(fields[2].trim().split("\\s+"));GitCommit commit=new GitCommit(fields[0],fields[1],parents,fields[3],fields[4],fields[5],fields[6]);lines.add(new GitGraphLine(line.substring(0,marker),commit));}
        return List.copyOf(lines);
    }
    public String commitDetails(String hash)throws IOException{if(hash==null||!hash.matches("[0-9a-fA-F]{7,64}"))throw new IOException("Identificador de commit no válido.");GitResult result=git(List.of("show","--no-renames","--stat","--format=commit %H%nAutor: %an <%ae>%nFecha: %ad%n%n    %s%n%n%b","--date=iso-local","--max-count=1",hash));if(!result.ok())throw new IOException(result.output());return result.output();}
    public List<GitFileChange> commitChanges(String hash)throws IOException{
        requireHash(hash);GitResult names=git(List.of("diff-tree","--root","--no-commit-id","--name-status","-r","-M",hash));if(!names.ok())throw new IOException(names.output());
        Map<String,String> states=new LinkedHashMap<>();for(String line:names.output().split("\\R")){String[] values=line.split("\\t");if(values.length<2)continue;String state=values[0],path=values[values.length-1];states.put(path,state);}
        GitResult stats=git(List.of("show","--format=","--numstat","--find-renames","--max-count=1",hash));if(!stats.ok())throw new IOException(stats.output());Map<String,long[]> counts=new LinkedHashMap<>();
        for(String line:stats.output().split("\\R")){String[] values=line.split("\\t",3);if(values.length<3)continue;counts.put(values[2],new long[]{number(values[0]),number(values[1])});}
        LinkedHashSet<String> paths=new LinkedHashSet<>(states.keySet());paths.addAll(counts.keySet());List<GitFileChange> result=new ArrayList<>();for(String path:paths){long[] count=counts.getOrDefault(path,new long[]{0,0});result.add(new GitFileChange(states.getOrDefault(path,"M"),path,count[0],count[1]));}return List.copyOf(result);
    }
    public String commitPatch(String hash,String path)throws IOException{requireHash(hash);String safe=safeGitPath(Path.of(Objects.toString(path,"")));GitResult result=git(List.of("show","--format=","--find-renames","--patch","--unified=3","--max-count=1",hash,"--",safe));if(!result.ok())throw new IOException(result.output());return result.output();}
    public String fileAtCommit(String hash,String path)throws IOException{requireHash(hash);String safe=safeGitPath(Path.of(Objects.toString(path,"")));GitResult result=git(List.of("show",hash+":"+safe));if(result.ok())return result.output();GitResult previous=git(List.of("show",hash+"^:"+safe));if(previous.ok())return previous.output();throw new IOException(result.output().isBlank()?"El archivo no existe en esta versión.":result.output());}
    public GitResult runConsole(String command)throws IOException{
        List<String> parts=parseCommand(command);if(!parts.isEmpty()&&parts.get(0).equalsIgnoreCase("git"))parts=new ArrayList<>(parts.subList(1,parts.size()));if(parts.isEmpty())throw new IOException("Escribe un comando Git.");
        Set<String> allowed=Set.of("status","diff","log","show","branch","switch","checkout","merge","rebase","add","restore","commit","fetch","pull","push","tag","remote","stash");String action=parts.get(0).toLowerCase(Locale.ROOT);if(!allowed.contains(action))throw new IOException("Comando no permitido en esta consola: "+action+". Usa solo operaciones Git del proyecto.");
        if(parts.stream().anyMatch(value->value.indexOf('\0')>=0||value.contains("\n")||value.contains("\r")))throw new IOException("El comando contiene caracteres no válidos.");return runGit(parts,root,Duration.ofMinutes(3));
    }
    public GitResult gitSummary()throws IOException{return git(List.of("status","--short","--branch"));}

    private GitResult git(List<String> arguments)throws IOException{if(!isGitRepository())throw new IOException("El proyecto todavía no es un repositorio Git.");return runGit(arguments,root,Duration.ofSeconds(20));}
    private GitResult gitNetwork(List<String> arguments)throws IOException{if(remoteUrl().isBlank())throw new IOException("Configura primero el repositorio remoto de GitHub.");return runGit(arguments,root,Duration.ofMinutes(5));}
    private String requiredBranch()throws IOException{String value=branch();if(value.isBlank())throw new IOException("Crea al menos un commit antes de enviar el proyecto.");return safeBranch(value);}
    private static void requireHash(String hash)throws IOException{if(hash==null||!hash.matches("[0-9a-fA-F]{7,64}"))throw new IOException("Identificador de commit no válido.");}
    private static long number(String value){try{return Long.parseLong(value);}catch(NumberFormatException ignored){return 0;}}
    private String safeGitPath(Path relative)throws IOException{if(relative==null||relative.isAbsolute()||relative.toString().isBlank()||relative.toString().startsWith("-")||relative.toString().indexOf('\n')>=0||relative.toString().indexOf('\r')>=0)throw new IOException("Ruta Git no válida.");Path target=root.resolve(relative).normalize();requireInside(target);if(insideGit(target))throw new IOException("La carpeta interna de Git está protegida.");return portable(root.relativize(target));}
    private static String safeRemote(String value)throws IOException{String remote=Objects.toString(value,"").trim();if(remote.isBlank()||remote.length()>2048||remote.indexOf('\n')>=0||remote.indexOf('\r')>=0)throw new IOException("Escribe una URL válida del repositorio GitHub.");return remote;}
    private static String safeBranch(String value)throws IOException{String branch=Objects.toString(value,"main").trim();if(branch.isBlank()||branch.startsWith("-")||branch.contains("..")||!branch.matches("[A-Za-z0-9._/-]+"))throw new IOException("El nombre de la rama no es válido.");return branch;}
    private static String safeRevision(String value)throws IOException{String revision=Objects.toString(value,"HEAD").trim();if(revision.isBlank()||revision.startsWith("-")||revision.contains("..")||revision.contains("\\")||revision.indexOf('\n')>=0||revision.indexOf('\r')>=0||!revision.matches("[A-Za-z0-9_./-]+"))throw new IOException("La revisión Git no es válida.");return revision;}
    private Path resolveSql(Path relative,boolean mayCreate)throws IOException{Path path=resolve(relative,mayCreate);if(!isSql(path))throw new IOException("El proyecto solo edita archivos .sql.");return path;}
    private Path resolve(Path relative,boolean mayCreate)throws IOException{if(relative==null||relative.isAbsolute())throw new IOException("Ruta de proyecto no válida.");Path target=root.resolve(relative).normalize();requireInside(target);if(insideGit(target))throw new IOException("La carpeta interna de Git está protegida.");if(!mayCreate&&!Files.exists(target))throw new NoSuchFileException(target.toString());return target;}
    private void requireInside(Path target)throws IOException{if(!target.startsWith(root)||target.equals(root))throw new IOException("La ruta debe permanecer dentro del proyecto.");}
    private boolean insideGit(Path path){return path.normalize().startsWith(root.resolve(".git"));}
    private Path resolveProjectFile(Path relative,boolean mayCreate)throws IOException{Path path=resolve(relative,mayCreate);if(!isProjectFile(path))throw new IOException("El proyecto solo admite archivos de texto seguros.");return path;}
    private static boolean isSql(Path path){return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql");}
    private static boolean isProjectFile(Path path){String name=path.getFileName().toString().toLowerCase(Locale.ROOT);return name.equals(".gitignore")||name.equals(".gitattributes")||name.endsWith(".sql")||name.endsWith(".md")||name.endsWith(".json")||name.endsWith(".yml")||name.endsWith(".yaml")||name.endsWith(".properties")||name.endsWith(".txt");}
    private static String portable(Path path){return path.toString().replace('\\','/');}
    private static List<String> parseCommand(String input)throws IOException{String text=Objects.toString(input,"").trim();List<String> result=new ArrayList<>();StringBuilder token=new StringBuilder();char quote=0;boolean escaped=false;for(int i=0;i<text.length();i++){char ch=text.charAt(i);if(escaped){token.append(ch);escaped=false;continue;}if(ch=='\\'&&quote!=0){escaped=true;continue;}if((ch=='\"'||ch=='\'')&&(quote==0||quote==ch)){quote=quote==0?ch:0;continue;}if(Character.isWhitespace(ch)&&quote==0){if(token.length()>0){result.add(token.toString());token.setLength(0);}continue;}token.append(ch);}if(escaped)token.append('\\');if(quote!=0)throw new IOException("Falta cerrar una comilla en el comando Git.");if(token.length()>0)result.add(token.toString());return result;}
    private static GitResult runGit(List<String> arguments,Path directory,Duration timeout)throws IOException{
        List<String> command=new ArrayList<>();command.add("git");command.addAll(arguments);return runCommand(command,directory,timeout);
    }
    private static List<String> githubCli(List<String> arguments){return withGithubCli(arguments);}
    private static List<String> withGithubCli(Collection<String> arguments){
        List<String> command=new ArrayList<>();command.add(githubCliExecutable());command.addAll(arguments);return command;
    }
    private static String githubCliExecutable(){
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        List<Path> candidates=new ArrayList<>();
        if(os.contains("win")){
            String local=System.getenv("LOCALAPPDATA"),programs=System.getenv("ProgramFiles");
            if(local!=null)candidates.add(Path.of(local,"Programs","GitHub CLI","gh.exe"));
            if(local!=null)candidates.add(Path.of(local,"Microsoft","WinGet","Links","gh.exe"));
            if(local!=null)candidates.addAll(winGetPackageExecutables(Path.of(local,"Microsoft","WinGet","Packages")));
            if(programs!=null){
                Path root=Path.of(programs,"GitHub CLI");
                candidates.add(root.resolve("gh.exe"));
                candidates.addAll(winGetPackageExecutables(root));
            }
            String programs32=System.getenv("ProgramFiles(x86)");
            if(programs32!=null){
                Path root=Path.of(programs32,"GitHub CLI");
                candidates.add(root.resolve("gh.exe"));
                candidates.addAll(winGetPackageExecutables(root));
            }
            // WinGet and enterprise installers may expose gh.exe only through
            // PATH. Inspect the directories captured by the running process
            // before falling back to ProcessBuilder's command lookup.
            String path=System.getenv("PATH");
            if(path!=null)for(String entry:path.split(Pattern.quote(File.pathSeparator))){
                if(!entry.isBlank())candidates.add(Path.of(entry,"gh.exe"));
            }
        }else{
            candidates.add(Path.of("/usr/local/bin/gh"));candidates.add(Path.of("/usr/bin/gh"));
            candidates.add(Path.of(System.getProperty("user.home",""),".local","bin","gh"));
            candidates.add(Path.of("/opt/homebrew/bin/gh"));
        }
        for(Path candidate:candidates)if(Files.isRegularFile(candidate))return candidate.toString();
        return "gh";
    }
    static boolean alreadyInstalledMessage(String output){
        String value=Normalizer.normalize(Objects.toString(output,""),Normalizer.Form.NFD)
                .replaceAll("\\p{M}+","").toLowerCase(Locale.ROOT);
        return value.contains("already installed") || value.contains("no available upgrade")
                || value.contains("no newer package versions")
                || (value.contains("no hay versiones mas recientes") && value.contains("paquete"));
    }
    private static List<Path> winGetPackageExecutables(Path root){
        if(root==null||!Files.isDirectory(root))return List.of();
        try(var files=Files.walk(root,6)){
            return files.filter(Files::isRegularFile)
                    .filter(path->path.getFileName().toString().equalsIgnoreCase("gh.exe"))
                    .sorted().toList();
        }catch(IOException ignored){return List.of();}
    }
    private static GitResult runCommand(List<String> command,Path directory,Duration timeout)throws IOException{return runCommand(command,directory,timeout,null);}
    private static GitResult runCommand(List<String> command,Path directory,Duration timeout,String stdin)throws IOException{
        ProcessBuilder builder=new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);builder.environment().put("GIT_TERMINAL_PROMPT","0");Process process;try{process=builder.start();}catch(IOException error){return new GitResult(127,"No se encontró "+command.get(0)+" en el equipo.");}ByteArrayOutputStream output=new ByteArrayOutputStream();Thread reader=new Thread(()->{try(InputStream input=process.getInputStream()){byte[] block=new byte[8192];int read,total=0;while((read=input.read(block))!=-1){int keep=Math.min(read,2_000_000-total);if(keep>0){output.write(block,0,keep);total+=keep;}}}catch(IOException ignored){}},"adisdb-git-output");reader.setDaemon(true);reader.start();
        if(stdin!=null){try(OutputStream stream=process.getOutputStream()){stream.write(stdin.getBytes(StandardCharsets.UTF_8));stream.flush();}catch(IOException ignored){}}
        try{if(!process.waitFor(timeout.toMillis(),TimeUnit.MILLISECONDS)){process.destroy();if(!process.waitFor(2,TimeUnit.SECONDS))process.destroyForcibly();throw new IOException("Git superó el tiempo límite de "+timeout.toSeconds()+" segundos.");}reader.join(2_000);}catch(InterruptedException error){Thread.currentThread().interrupt();process.destroyForcibly();throw new IOException("Operación Git interrumpida.",error);}String text=output.toString(StandardCharsets.UTF_8);return new GitResult(process.exitValue(),text.stripTrailing());
    }
}
