package com.nexodb.ai;

import com.nexodb.util.Json;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class AiClientTest {
    public static void main(String[] args)throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);AtomicReference<Map<String,Object>> sent=new AtomicReference<>();AtomicReference<String> auth=new AtomicReference<>();AtomicInteger redirected=new AtomicInteger();
        server.createContext("/chat",exchange->{try{sent.set(Json.object(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));auth.set(exchange.getRequestHeaders().getFirst("Authorization"));byte[] response=Json.stringify(Map.of("choices",List.of(Map.of("message",Map.of("content","```sql\nSELECT 'mañana' AS name;\n```\nPropuesta para revisar."))))).getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);}finally{exchange.close();}});
        server.createContext("/v1/database-agent/chat",exchange->{try{sent.set(Json.object(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));auth.set(exchange.getRequestHeaders().getFirst("Authorization"));byte[] response=Json.stringify(Map.of("text","Revisé el esquema visible.","sql","SELECT 2;","warnings",List.of("Confirma el plan."))).getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);}finally{exchange.close();}});
        server.createContext("/redirect",exchange->{exchange.getResponseHeaders().add("Location","http://127.0.0.1:"+server.getAddress().getPort()+"/leak");exchange.sendResponseHeaders(302,-1);exchange.close();});
        server.createContext("/leak",exchange->{redirected.incrementAndGet();exchange.sendResponseHeaders(500,-1);exchange.close();});
        server.createContext("/error",exchange->{byte[] response="secret-test-key".getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(401,response.length);exchange.getResponseBody().write(response);exchange.close();});
        server.start();
        try {
            String base="http://127.0.0.1:"+server.getAddress().getPort();var config=new AiConfig(AiConfig.Provider.COMPATIBLE,URI.create(base+"/chat"),"test-model");
            AiClient.Answer answer=new AiClient().request(config,"secret-test-key".toCharArray(),AiClient.Task.OPTIMIZE_QUERY,"Conserva NULL","SELECT 1","Motor: H2; tabla \"mañana\"","");
            equal("SELECT 'mañana' AS name;",answer.sql());equal("Bearer secret-test-key",auth.get());equal("test-model",sent.get().get("model"));
            if(!Json.stringify(sent.get()).contains("Conserva NULL"))throw new AssertionError("Request lost Unicode/context");
            if(sent.get().containsKey("tools"))throw new AssertionError("AI must not have execution tools");
            var vickyConfig=new AiConfig(AiConfig.Provider.VICKY,URI.create(base+"/v1/database-agent/chat"),"");AiClient.Answer vicky=new AiClient().request(vickyConfig,"vicky-private-token".toCharArray(),AiClient.Task.GENERATE,"Crea una consulta","","Motor: H2","");equal("SELECT 2;",vicky.sql());equal("Bearer vicky-private-token",auth.get());contains(sent.get().get("instruction").toString(),"Crea una consulta");contains(sent.get().get("instruction").toString(),"Motor: H2");if(sent.get().containsKey("model"))throw new AssertionError("Vicky selects its own model");
            String join="SELECT * FROM `ct_ventas` AS v JOIN `ct_clientes` AS c ON v.id_cliente=c.identificacion";
            String schema="Motor: MySQL\nct_ventas: id_cliente BIGINT\nct_clientes: identificacion BIGINT PRIMARY KEY\nINDEX ix_cliente (id_cliente)";
            String plan="Index lookup using ix_cliente; actual time=0.01..3 rows=10 loops=1";
            new AiClient().request(vickyConfig,"vicky-private-token".toCharArray(),AiClient.Task.OPTIMIZE_QUERY,"",join,schema,plan);
            String vickyInstruction=sent.get().get("instruction").toString();for(String required:List.of("Optimizar consulta",join,schema,plan))contains(vickyInstruction,required);
            equal(join,sent.get().get("sql"));equal(schema,sent.get().get("schema"));equal(plan,sent.get().get("plan"));
            String preview=AiClient.preview(vickyConfig,AiClient.Task.OPTIMIZE_QUERY,"",join,schema,plan);contains(preview,"JSON enviado");contains(preview,schema);if(preview.contains("vicky-private-token"))throw new AssertionError("Preview leaked API key");contains(vicky.diagnostics(),"HTTP 200");
            new AiClient().request(new AiConfig(AiConfig.Provider.OLLAMA,URI.create(base+"/chat"),"local-test"),new char[0],AiClient.Task.GENERATE,"Generate a SELECT","","H2","");equal(null,auth.get());
            var openai=new AiConfig(AiConfig.Provider.OPENAI,URI.create(AiConfig.Provider.OPENAI.defaultEndpoint()),"user-selected-model");var body=AiClient.requestBody(openai,AiClient.Task.OPTIMIZE_PROCEDURE,"Preserve parameters","CREATE PROCEDURE x AS SELECT 1","SQL Server","");equal(false,body.get("store"));equal("user-selected-model",body.get("model"));if(body.containsKey("tools"))throw new AssertionError("Unexpected tools");var generated=AiClient.requestBody(openai,AiClient.Task.GENERATE,"Agrega una columna ice con contenido 1","","Motor: MySQL\nTABLE bm_productos","");contains(generated.get("instructions").toString(),"1 AS ice");contains(generated.get("instructions").toString(),"'ice' AS 1");
            verifySqlResponses();
            verifyVickyResponses();
            verifyReadOnlyDraft();
            for(String path:List.of("/redirect","/error"))try{new AiClient().request(new AiConfig(AiConfig.Provider.COMPATIBLE,URI.create(base+path),"model"),"secret-test-key".toCharArray(),AiClient.Task.GENERATE,"SQL","","","");throw new AssertionError("Expected HTTP error");}catch(java.io.IOException error){if(error.getMessage().contains("secret-test-key"))throw new AssertionError("Error leaked credential");}
            equal(0,redirected.get());
            for(String url:List.of("http://external.example/chat","https://user:password@example.com/chat","https://example.com/chat?key=secret"))try{new AiConfig(AiConfig.Provider.COMPATIBLE,URI.create(url),"model");throw new AssertionError("Unsafe endpoint accepted");}catch(IllegalArgumentException expected){}
            var tailscale=new AiConfig(AiConfig.Provider.VICKY,URI.create(AiConfig.Provider.VICKY.defaultEndpoint()),"");equal("vicky-core",tailscale.model());
            String naturalPrompt=AiClient.prompt(AiClient.Task.GENERATE,"Obtén los usuarios activos","","Motor: MySQL\nBase seleccionada: aitrol_db\nTABLE users\n  estado TINYINT","");contains(naturalPrompt,"lenguaje natural");contains(naturalPrompt,"Base seleccionada: aitrol_db");contains(naturalPrompt,"sin ejecutarlo");
            contains(AiClient.prompt(AiClient.Task.GENERATE, "Primera fila", "", "Motor: SQL Server\nBase seleccionada: qa", ""), "TOP (n)");
            contains(AiClient.prompt(AiClient.Task.GENERATE, "Primera fila", "", "Motor: Oracle\nBase seleccionada: qa", ""), "FETCH FIRST n ROWS ONLY");
            try{AiClient.prompt(AiClient.Task.GENERATE,"x".repeat(200001),"","","");throw new AssertionError("Unbounded context accepted");}catch(IllegalArgumentException expected){}
        }finally{server.stop(0);}
        System.out.println("AiClientTest: OK (HTTP contract, response completion, refusal, one unambiguous SQL block, Unicode, no tools, no redirects or credential disclosure)");
    }

    private static void verifySqlResponses() throws Exception {
        String sql = "SELECT 'mañana\u2028tarde'\r\nAS label;";
        String reply = "```PostgreSQL\r\n" + sql + "\r\n```\r\nExplain the result.";
        var block = Map.of("type", "output_text", "text", reply);
        var complete = AiClient.decode(AiConfig.Provider.OPENAI, responses("completed", "completed", List.of(block)), "HTTP 200");
        equal(sql, complete.sql());
        for (String status : List.of("incomplete", "failed", "in_progress", "cancelled")) {
            var answer = AiClient.decode(AiConfig.Provider.OPENAI, responses(status, "completed", List.of(block)), "HTTP 200");
            equal("", answer.sql());
            contains(answer.text(), sql);
        }
        equal("", AiClient.decode(AiConfig.Provider.OPENAI,
                responses("completed", "incomplete", List.of(block)), "HTTP 200").sql());
        var refused = AiClient.decode(AiConfig.Provider.OPENAI, responses("completed", "completed",
                List.of(block, Map.of("type", "refusal", "refusal", "No hay autorización."))), "HTTP 200");
        equal("", refused.sql());
        contains(refused.text(), "No hay autorización.");
        equal(AiClient.Status.REFUSED, refused.status());

        for (String reason : List.of("length", "content_filter", "tool_calls", "function_call")) {
            var answer = AiClient.decode(AiConfig.Provider.COMPATIBLE, completion(reason, reply), "HTTP 200");
            equal("", answer.sql());
            contains(answer.text(), sql);
            contains(answer.diagnostics(), "El SQL no se cargó");
            equal(AiClient.Status.INCOMPLETE, answer.status());
        }
        var unknown = new LinkedHashMap<String, Object>();
        unknown.put("finish_reason", null);
        unknown.put("message", Map.of("content", reply));
        equal("", AiClient.decode(AiConfig.Provider.OLLAMA, Map.of("choices", List.of(unknown)), "HTTP 200").sql());
        equal(sql, AiClient.decode(AiConfig.Provider.COMPATIBLE, completion("stop", reply), "HTTP 200").sql());
        equal("SELECT TOP (1) id FROM dbo.invoice;", AiClient.decode(AiConfig.Provider.OLLAMA,
                completion("stop", "~~~TSQL\nSELECT TOP (1) id FROM dbo.invoice;\n~~~"), "HTTP 200").sql());
        var alternatives = AiClient.decode(AiConfig.Provider.COMPATIBLE,
                completion("stop", reply + "\n\n```sql\nSELECT 2;\n```"), "HTTP 200");
        equal("", alternatives.sql());
        contains(alternatives.diagnostics(), "varios bloques SQL");
        equal(AiClient.Status.AMBIGUOUS_SQL, alternatives.status());
        var unfinished = AiClient.decode(AiConfig.Provider.OLLAMA,
                completion("stop", "```sql\nSELECT 2;"), "HTTP 200");
        equal("", unfinished.sql());
        contains(unfinished.diagnostics(), "bloque SQL quedó abierto");
        equal("", AiClient.decode(AiConfig.Provider.COMPATIBLE,
                completion("stop", "````text\n```sql\nSELECT 3;\n```\n````"), "HTTP 200").sql());
        equal("SELECT 4;", AiClient.decode(AiConfig.Provider.COMPATIBLE,
                completion("stop", "```text\nNotes\n```\n```sql\nSELECT 4;\n```"), "HTTP 200").sql());
    }

    private static void verifyVickyResponses() throws Exception {
        var clarification = AiClient.vickyAnswer(Map.of("text", "¿Qué columna representa el canal?"), "HTTP 200");
        equal("", clarification.sql());
        equal(AiClient.Status.COMPLETE, clarification.status());
        var fenced = AiClient.vickyAnswer(Map.of("sql", "```sql\nSELECT 1;\n```"), "HTTP 200");
        equal("SELECT 1;", fenced.sql());
        var truncated = AiClient.vickyAnswer(Map.of("sql", "```sql\nSELECT 1;"), "HTTP 200");
        equal("", truncated.sql());
        equal(AiClient.Status.INCOMPLETE, truncated.status());
        var alternatives = AiClient.vickyAnswer(Map.of("sql", "```sql\nSELECT 1;\n```\n```sql\nSELECT 2;\n```"), "HTTP 200");
        equal("", alternatives.sql());
        equal(AiClient.Status.AMBIGUOUS_SQL, alternatives.status());
    }

    private static void verifyReadOnlyDraft() throws Exception {
        var mysql = com.nexodb.model.DatabaseType.MYSQL;
        var read = new AiClient.Answer("Consulta.", "SELECT id FROM qa_order;");
        equal(read, AiClient.restrictToReadOnly(read, mysql));
        for (String sql : List.of("DELETE FROM qa_order WHERE id = 10;", "USE other_db;", "SELECT id FROM qa_order; UPDATE qa_order SET id=2;",
                "SELECT id FROM qa_order FOR UPDATE;")) {
            var rejected = AiClient.restrictToReadOnly(new AiClient.Answer("Revisa el SQL.", sql), mysql);
            equal("", rejected.sql());
            equal(AiClient.Status.READ_ONLY_REJECTED, rejected.status());
            equal("Revisa el SQL.", rejected.text());
        }
    }

    private static Map<String, Object> responses(String status, String messageStatus, List<Map<String, String>> content) {
        return Map.of("status", status, "output", List.of(Map.of("type", "message", "status", messageStatus, "content", content)));
    }

    private static Map<String, Object> completion(String finish, String text) {
        return Map.of("choices", List.of(Map.of("finish_reason", finish, "message", Map.of("content", text))));
    }
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void contains(String value,String text){if(!value.contains(text))throw new AssertionError("Missing "+text+" in "+value);}
}
