package com.czhcc.agentgraph;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class ChatTest {
    private final HttpClient client = TestLogin.client();
    private final JsonMapper json = JsonMapper.builder().build();
    private String csrf;
    @org.springframework.beans.factory.annotation.Autowired javax.sql.DataSource database;
    @Value("${local.server.port}") int port;

    @AfterEach
    void close() { client.close(); }

    @Test
    void directChatTracksAgentAndKeepsHistoryAfterRemoval() throws Exception {
        csrf = TestLogin.login(client, port);
        var profile = api("agents", Map.of("name","独立会话助手","enabled",true,"systemPrompt","简要回答"),201);
        var id = profile.get("id").asString();
        var flows = api("workflows", null, 200);
        api("chats", Map.of("agentId",id,"input",""),400);
        api("chats", Map.of("agentId",id,"workflowId",id,"revision",1,"input","冲突"),400);
        api("chats", Map.of("agentId",id,"revision",1,"input","冲突"),400);
        api("chats", Map.of("agentId",java.util.UUID.randomUUID(),"input","不存在"),400);
        var first = api("chats", Map.of("agentId",id,"input","第一问"),202);
        var chat = first.get("chat");
        assertEquals("AGENT",chat.get("kind").asString());
        assertEquals(id,chat.get("agentId").asString());
        assertEquals("独立会话助手",chat.get("agentName").asString());
        assertTrue(chat.get("workflowId").isNull());
        String path = "chats/" + chat.get("id").asString();
        var result = finished(path,first);
        assertEquals(1,result.get("steps").size());
        var step = result.get("steps").get(0);
        assertEquals("AGENT",step.get("type").asString());
        assertEquals("独立会话助手 v1",step.get("agent").asString());
        assertTrue(step.get("model").asString().contains("offline-echo"));
        assertEquals("第一问",step.get("input").asString());
        assertEquals("【演示回显】第一问",step.get("output").asString());
        api(path+"/turns", Map.of("expectedTurn",0,"input","并发"),409);
        api("agents/"+id,Map.of("name","新名称","enabled",true,"expectedVersion",0,"systemPrompt","简洁作答"),200);
        var second = api(path+"/turns",Map.of("expectedTurn",1,"input","接着说"),202);
        var more = finished(path,second);
        assertEquals(1,more.get("message").get("contextSize").asInt());
        assertEquals("新名称 v2",more.get("steps").get(0).get("agent").asString());
        api("agents/"+id+"/enabled",Map.of("enabled",false,"expectedVersion",1),200);
        api(path+"/turns", Map.of("expectedTurn",2,"input","不应执行"),400);
        api("chats", Map.of("agentId",id,"input","已停用"),400);
        api("agents/"+id+"/delete",Map.of("expectedVersion",2),200);
        api(path+"/turns", Map.of("expectedTurn",2,"input","已删除"),400);
        assertEquals(2,api(path,null,200).get("messages").size());
        assertEquals(result,finished(path,first));
        assertEquals(flows,api("workflows",null,200));
    }

    @Test
    void deletesOnlyOwnedChatAndItsTurnsWithCurrentTurnCount() throws Exception {
        csrf = TestLogin.login(client, port);
        var profile = api("agents", Map.of("name","删除测试助手","enabled",true,"systemPrompt","简要回答"),201);
        var request = Map.of("agentId", profile.get("id").asString(), "input", "相同标题");
        var first = api("chats", request, 202);
        var id = first.at("/chat/id").asString();
        var path = "chats/" + id;
        finished(path, first);
        finished(path, api(path + "/turns", Map.of("expectedTurn", 1, "input", "下一轮"), 202));
        var other = api("chats", request, 202);
        var otherPath = "chats/" + other.at("/chat/id").asString();
        var detail = finished(otherPath, other);

        var delete = Map.of("expectedTurn", 2);
        csrf = null;
        api(path + "/delete", delete, 403);
        csrf = TestLogin.token(client, port);
        api(path + "/delete", Map.of("expectedTurn", 1), 409);
        assertEquals(2, api(path, null, 200).get("messages").size());
        assertTrue(api(path + "/delete", delete, 200).get("deleted").asBoolean());
        api(path, null, 404);
        api(path + "/turns/" + first.at("/message/id").asString(), null, 404);
        api(path + "/delete", delete, 404);
        assertFalse(api("chats", null, 200).toString().contains(id));
        assertEquals(detail, finished(otherPath, other));
        try (var c = database.getConnection();
             var q = c.prepareStatement("select count(*) from ag_chat_turn where chat_id=?");
             var changeOwner = c.prepareStatement("update ag_chat set owner_name='another' where id=?")) {
            q.setObject(1, java.util.UUID.fromString(id));
            try (var rows = q.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            changeOwner.setObject(1, java.util.UUID.fromString(other.at("/chat/id").asString()));
            assertEquals(1, changeOwner.executeUpdate());
            api(otherPath + "/delete", Map.of("expectedTurn", 1), 404);
        }
    }

    @Test
    void protectsHistoryAndRequiresCsrfForWrites() throws Exception {
        api("chats", null, 401);
        api("workflows", null, 401);
        api("runtime", null, 401);
        TestLogin.login(client, port);
        api("chats", Map.of(), 403);
        csrf = TestLogin.token(client, port);
        api("chats", null, 200);
        api("logout", Map.of(), 204);
        api("chats", null, 401);
    }

    @Test
    void pinsVersionAndPersistsFailedNodesWithoutPoisoningNextTurn() throws Exception {
        csrf = TestLogin.login(client, port);
        var flow = json.readTree("""
                {"version":1,"name":"模板","nodes":[
                 {"id":"a","type":"START","label":"开始","value":"","x":1,"y":0},
                 {"id":"b","type":"TEMPLATE","label":"重复","value":"{{input}}{{input}}{{input}}","x":1,"y":100},
                 {"id":"c","type":"END","label":"结束","value":"","x":1,"y":200}],
                 "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]}
                """);
        var workflow = api("workflows", Map.of("workflow", flow), 201).get("id").asString();
        var first = api("chats", Map.of("workflowId", workflow, "revision", 1, "input", "好"), 202);
        String path = "chats/" + first.get("chat").get("id").asString();
        var success = finished(path, first);
        assertEquals("好好好", success.get("message").get("answer").asString());
        assertEquals("好", success.get("steps").get(1).get("input").asString());
        var changed = json.readTree(flow.toString().replace("{{input}}{{input}}{{input}}", "新版本"));
        api("workflows/" + workflow + "/versions", Map.of("expectedRevision", 1, "workflow", changed), 200);
        api(path + "/turns", Map.of("expectedTurn", 0, "input", "过期"), 409);
        var second = api(path + "/turns", Map.of("expectedTurn", 1, "input", "x".repeat(5500)), 202);
        var failed = finished(path, second);
        assertEquals("FAILED", failed.get("message").get("status").asString());
        assertEquals(2, failed.get("steps").size());
        assertEquals("FAILED", failed.get("steps").get(1).get("status").asString());
        var third = api(path + "/turns", Map.of("expectedTurn", 2, "input", "新"), 202);
        var reply = finished(path, third).get("message");
        assertEquals("新新新", reply.get("answer").asString());
        assertEquals(1, reply.get("contextSize").asInt());
        var restored = api(path, null, 200);
        assertEquals(3, restored.get("messages").size());
        assertEquals(1, restored.get("chat").get("revision").asInt());
        assertEquals(1, api(path + "?before=2", null, 200).get("messages").size());
        assertEquals(success, finished(path, first));
    }

    @Test
    void conversationUpdatesCommitOnceOnSuccessAndStayIsolatedAcrossRuns() throws Exception {
        csrf=TestLogin.login(client,port);
        var flow=json.readTree("""
                {"version":1,"name":"隔离","variables":[
                 {"scope":"conversation","name":"total","type":"Number","defaultValue":"0"},
                 {"scope":"vars","name":"once","type":"Number","defaultValue":"0"}],
                 "nodes":[{"x":0,"y":0,"id":"s","type":"START","label":"开始"},
                 {"x":0,"y":0,"id":"count","type":"ASSIGN","label":"更新","assignments":[
                   {"target":"conversation.total","operation":"ADD","value":"1"},
                   {"target":"vars.once","operation":"ADD","value":"1"}]},
                 {"x":0,"y":0,"id":"ask","type":"INPUT","label":"审核","value":"已处理 {{conversation.total}}"},
                 {"x":0,"y":0,"id":"check","type":"ASSIGN","label":"复核","assignments":[
                   {"target":"vars.once","operation":"ADD","value":"{{input}}"}]},
                 {"x":0,"y":0,"id":"e","type":"END","label":"结束","config":{"input":"{{conversation.total}}/{{vars.once}}"}}],
                 "edges":[{"source":"s","target":"count"},{"source":"count","target":"ask"},
                   {"source":"ask","target":"check"},{"source":"check","target":"e"}]}
                """);
        var saved=api("workflows",Map.of("workflow",flow),201);
        assertEquals("total",saved.at("/workflow/variables/0/name").asString());
        var request=Map.of("workflowId",saved.get("id").asString(),"revision",1,"input","一");
        var first=api("chats",request,202);
        var path="chats/"+first.at("/chat/id").asString();
        for (int i=1;i<=3;i++) {
            var turn=i==1 ? first : api(path+"/turns",Map.of("expectedTurn",i-1,"input","继续"),202);
            var waiting=finished(path,turn);
            assertEquals("已处理 "+(i==1?1:2),waiting.at("/message/answer").asString());
            var reply=Map.of("nodeId","ask","reply",i==2?"无效":"2");
            api(path+"/turns/"+turn.at("/message/id").asString()+"/resume",reply,202);
            var end=finished(path,turn);
            if (i==2) assertEquals("FAILED",end.at("/message/status").asString());
            else assertEquals((i==1?"1":"2")+"/3",end.at("/message/answer").asString());
        }
        assertEquals("1",finished(path,first).at("/steps/1/changes/0/after").asString());
        var other=api("chats",request,202);
        assertEquals("已处理 1",finished("chats/"+other.at("/chat/id").asString(),other).at("/message/answer").asString());
        var waitingPath = "chats/" + other.at("/chat/id").asString();
        api(waitingPath + "/delete", Map.of("expectedTurn", 1), 200);
        api(waitingPath + "/turns/" + other.at("/message/id").asString() + "/resume",
                Map.of("nodeId", "ask", "reply", "2"), 404);
        assertEquals(3, api(path, null, 200).get("messages").size());
        assertEquals("已处理 1",api("runs",Map.of("workflow",flow,"input","试运行"),200).get("output").asString());
    }

    @Test
    void globalVariablesAreVersionedAndSecretsCannotBeRendered() throws Exception {
        csrf=TestLogin.login(client,port);
        var secret=Map.of("name","ticketToken","type","String","sensitive",true,"value","dummy-credential");
        var token=api("environment",secret,200);
        assertTrue(token.get("value").isNull());
        try (var c=database.getConnection(); var q=c.prepareStatement("select stored_value from ag_environment where name=?")) {
            q.setString(1,"ticketToken");
            try (var rows=q.executeQuery()) {
                assertTrue(rows.next());
                assertFalse(rows.getString(1).contains("dummy-credential"));
            }
        }
        assertFalse(api("environment",null,200).toString().contains("dummy-credential"));
        var flow="""
                {"version":1,"name":"环境变量","nodes":[
                {"x":0,"y":0,"id":"s","type":"START","label":"开始"},{"x":0,"y":0,"id":"e","type":"END","label":"结束",
                "config":{"input":"{{env.ticketToken}}"}}],"edges":[{"source":"s","target":"e"}]}
                """;
        api("workflows/validate",json.readTree(flow),400);
        api("environment",Map.of("name","ticketToken","type","String","sensitive",false,"value","x","expectedVersion",0),400);
        api("environment/ticketToken/delete",Map.of("expectedVersion",0),200);
        var env=Map.of("name","regionCode","type","String","value","广州","sensitive",false);
        api("environment",env,200);
        var draft=json.readTree(flow.replace("ticketToken","regionCode"));
        var run=Map.of("workflow",draft,"input","试运行");
        assertEquals("广州",api("runs",run,200).get("output").asString());
        var change=Map.of("name","regionCode","type","String","value","深圳","sensitive",false,"expectedVersion",0);
        api("environment",change,200);
        api("environment",change,409);
        assertEquals("深圳",api("runs",run,200).get("output").asString());
        api("environment/regionCode/delete",Map.of("expectedVersion",1),200);
        api("workflows/validate",draft,400);
    }

    @Test
    void systemValuesFollowTheAuthenticatedTurnAcrossPreviewResumeAndFollowUp() throws Exception {
        csrf = TestLogin.login(client,port);
        var flow = json.readTree("""
                {"version":1,"name":"系统变量","nodes":[
                 {"id":"s","type":"START","label":"开始","x":0,"y":0},
                 {"id":"ask","type":"INPUT","label":"补充","value":"{{sys.query}}|{{sys.run_id}}","x":0,"y":100},
                 {"id":"e","type":"END","label":"结束","x":0,"y":200,"config":{
                 "input":"{{sys.query}}|{{input}}|{{sys.user_id}}|{{sys.workflow_id}}|{{sys.conversation_id}}|{{sys.run_id}}|{{sys.turn_number}}"}}],
                 "edges":[{"source":"s","target":"ask"},{"source":"ask","target":"e"}]}
                """);
        var draft = api("runs", Map.of("workflow",flow,"input","试运行"),200);
        var run = draft.get("runId").asString();
        var reply = Map.of("nodeId","ask","reply","补充");
        assertEquals("试运行|补充|admin|||"+run+"|1",
                api("runs/"+run+"/resume",reply,200).get("output").asString());
        var workflow = api("workflows",Map.of("workflow",flow),201).get("id").asString();
        var saved = api("runs",Map.of("workflow",flow,"workflowId",workflow,"input","已保存"),200);
        run = saved.get("runId").asString();
        assertEquals("已保存|补充|admin|"+workflow+"||"+run+"|1",
                api("runs/"+run+"/resume",reply,200).get("output").asString());
        api("runs",Map.of("workflow",flow,"workflowId",java.util.UUID.randomUUID(),"input","无效"),400);

        var first = api("chats",Map.of("workflowId",workflow,"revision",1,"input","问题1"),202);
        var id = first.get("chat").get("id").asString();
        var path = "chats/"+id;
        for (int i=1;i<=2;i++) {
            var turn = i==1 ? first : api(path+"/turns",Map.of("expectedTurn",i-1,"input","问题"+i),202);
            run = turn.get("message").get("id").asString();
            assertEquals("问题"+i+"|"+run,finished(path,turn).get("message").get("answer").asString());
            api(path+"/turns/"+run+"/resume",reply,202);
            assertEquals("问题"+i+"|补充|admin|"+workflow+"|"+id+"|"+run+"|"+i,
                    finished(path,turn).get("message").get("answer").asString());
        }
    }

    @Test
    void pinsSubflowRevisionsAndConsumesOnlyOneReplyPerGate() throws Exception {
        csrf = TestLogin.login(client,port);
        var child = """
                {"version":1,"name":"子流程","nodes":[
                 {"id":"s","type":"START","label":"开始","x":1,"y":0},
                 {"id":"t","type":"TEMPLATE","label":"标注","value":"V1 {{input}} {{sys.query}} {{sys.workflow_id}}","x":1,"y":100},
                 {"id":"e","type":"END","label":"结束","x":1,"y":200}],
                 "edges":[{"source":"s","target":"t"},{"source":"t","target":"e"}]}
                """;
        var id = api("workflows",Map.of("workflow",json.readTree(child)),201).get("id").asString();
        var parent = json.readTree("""
                {"version":1,"name":"交互","nodes":[
                 {"id":"s","type":"START","label":"开始","x":0,"y":0},
                 {"id":"child","type":"SUBFLOW","label":"调用","value":"","x":0,"y":100,
                  "config":{"workflowId":"%s","revision":"1","input":"已分流"}},
                 {"id":"ask","type":"INPUT","label":"补充","value":"补充 {{input}}","x":0,"y":200},
                 {"id":"e","type":"END","label":"结束","config":{"input":"{{child.output}} / {{ask.output}}"},"x":0,"y":300}],
                 "edges":[{"source":"s","target":"child"},{"source":"child","target":"ask"},{"source":"ask","target":"e"}]}
                """.formatted(id));
        var workflow = api("workflows",Map.of("workflow",parent),201).get("id").asString();
        api("workflows/"+id+"/versions",Map.of("expectedRevision",1,"workflow",json.readTree(child.replace("V1","V2"))),200);
        var first=api("chats",Map.of("workflowId",workflow,"revision",1,"input","水泵"),202);
        var path="chats/"+first.get("chat").get("id").asString();
        var paused=finished(path,first);
        assertEquals("WAITING",paused.get("message").get("status").asString());
        assertEquals("补充 V1 已分流 水泵 "+id,paused.get("message").get("answer").asString());
        assertEquals("WAITING",api(path,null,200).get("messages").get(0).get("status").asString());
        api(path+"/turns",Map.of("expectedTurn",1,"input","不应新增"),409);
        var url=path+"/turns/"+first.get("message").get("id").asString()+"/resume";
        api(url,Map.of("nodeId","other","reply","X"),409);
        var reply=Map.of("nodeId","ask","reply","跟进");
        api(url,reply,202);
        api(url,reply,409);
        var end=finished(path,first);
        assertEquals("V1 已分流 水泵 "+id+" / 跟进",end.get("message").get("answer").asString());
        assertEquals(7,end.get("steps").size());
        assertEquals("child/1/t",end.get("steps").get(3).get("id").asString());
    }

    private JsonNode finished(String path, JsonNode accepted) throws Exception {
        for (int i = 0; i < 200; i++) {
            var detail = api(path + "/turns/" + accepted.get("message").get("id").asString(), null, 200);
            if (!detail.get("message").get("status").asString().equals("RUNNING")) return detail;
            Thread.sleep(25);
        }
        return fail("Timed out waiting for chat turn");
    }

    private JsonNode api(String path, Object body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(TestLogin.url(port, path));
        if (csrf != null) builder.header("X-CSRF-TOKEN", csrf);
        if (body != null) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return status == 200 || status == 201 || status == 202 ? json.readTree(response.body()) : null;
    }
}
