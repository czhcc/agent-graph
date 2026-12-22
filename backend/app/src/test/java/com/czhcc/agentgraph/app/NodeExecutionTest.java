package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import com.czhcc.agentgraph.common.Workflow.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.czhcc.agentgraph.common.Workflow.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class NodeExecutionTest {
    final AgentNode agent = new AgentNode("demo","","","");
    final GraphEngine engine = new GraphEngine(agent);
    Node n(String id, Type type, String value,String... args) {
        var config = new HashMap<String,String>();
        for (int i=0;i<args.length;i+=2) config.put(args[i],args[i+1]);
        return new Node(id,type,id,value,0,0,null,null,null,null,config);
    }
    Workflow line(Node... middle) {
        var nodes = new ArrayList<>(List.of(middle));
        nodes.addFirst(n("s",START,""));
        nodes.add(n("e",END,""));
        var edges = new ArrayList<Edge>();
        for (int i=1;i<nodes.size();i++) edges.add(new Edge(nodes.get(i-1).id(),nodes.get(i).id(),""));
        return new Workflow(1,"line",nodes,edges);
    }
    Workflow split(Node fork,Node a,Node b, Node tail) {
        return new Workflow(1,"split",List.of(n("s",START,""),fork,a,b,tail,n("e",END,"")),List.of(
                new Edge("s","f",""),new Edge("f","a","yes"),new Edge("f","b","no"),
                new Edge("a","t",""),new Edge("b","t",""),new Edge("t","e","")));
    }

    @Test void referencesAndCollections() {
        var flow = line(n("x",EXTRACT,"name,age"),n("v",ASSIGN,"person","input","{{x.output.name}}"),
                n("l",LOOP,"{{previous}}{{index}}","limit","4","until","2"),
                n("i",ITERATE,"{{index}}-{{item}}","input","a\nb\nb"),
                n("list",LIST,"","mode","count"),
                n("c",CODE,"#number * 2 + 1"),n("out",OUTPUT,"{{vars.person}} {{l.output}} {{i.output.1}} {{c.input}} {{input}}"));
        assertEquals("张三 张三12 2-b 3 7.0",engine.run(flow,"{\"name\":\"张三\",\"age\":28}").output());
        assertThrows(IllegalArgumentException.class,()->engine.validate(line(n("a",CODE,"#input.toString()"))));
        assertThrows(IllegalArgumentException.class,()->engine.validate(line(n("a",TEMPLATE,"{{e.output}}"))));
        assertThrows(IllegalArgumentException.class,()->engine.validate(line(n("a",TEMPLATE,"{{a.output}}"))));
    }

    @Test void classificationRoutesByLabelButBothModelsReceiveTheOriginalQuestion() {
        var flow = split(n("f",CLASSIFY,"天气,数学计算"),
                n("a",AGENT,"气象助手","input","{{sys.query}}"),
                n("b",LLM,"计算助手","input","{{sys.query}}"),
                n("t",TEMPLATE,"{{f.output}} / {{input}}"));
        assertEquals("数学计算 / 【演示回显】1加1等于几",engine.run(flow,"1加1等于几").output());
        assertEquals("天气 / 【演示回显】广州天气如何",engine.run(flow,"广州天气如何").output());
    }

    @Test void systemKeysAreExactAndLiteralAndDoNotHideAnExistingNodeNamedSys() {
        var flow = line(n("sys",TEMPLATE,"前一步"), n("t",TEMPLATE,"{{sys.output}} / {{sys.query}}"));
        assertEquals("前一步 / {{sys.user_id}}",engine.run(flow,"{{sys.user_id}}").output());
        for (String key : List.of("sys.unknown", "sys.query.foo", "sys.user_id.foo?", "sys.secret?")) {
            assertThrows(IllegalArgumentException.class,()->engine.validate(line(n("t",TEMPLATE,"{{"+key+"}}"))));
        }
        String query = "双引号\"、换行\n和反斜杠\\";
        var vars = new Variables(RunContext.preview(query,"run","admin",null));
        var body = vars.render("{\"q\":\"{{sys.query}}\"}","其他",Map.of(),true);
        assertEquals(query,Variables.JSON.readTree(body).get("q").asString());
    }

    @Test void retrievalAndModel() {
        var flow = line(n("kb",KNOWLEDGE,"广州 供电\n深圳 交通","limit","1"),
                n("doc",DOCUMENT,"# **工单**"),n("l",LLM,"整理","input","{{doc.output}} {{kb.output}}"));
        assertEquals("【演示回显】工单 广州 供电",engine.run(flow,"广州").output());
    }

    @Test void branchInputsAreExplicitlyOptional() {
        var fork=n("f",CLASSIFY,"故障,其他");
        var a=n("a",TEMPLATE,"已报修");
        var b=n("b",TEMPLATE,"普通");
        var flow=split(fork,a,b,n("t",AGGREGATE,"{{a.output?}}\n{{b.output?}}"));
        assertEquals("已报修",engine.run(flow,"报告故障").output());
        assertEquals("普通",engine.run(flow,"咨询一下").output());
        assertThrows(IllegalArgumentException.class,()->engine.validate(split(fork,a,b,n("t",TEMPLATE,"{{a.output}}"))));
    }

    @Test void parallelPathsOverlapAndJoinInPortOrder() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var latch = new CountDownLatch(2);
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(pool);
            server.createContext("/",exchange -> {
                latch.countDown();
                try { assertTrue(latch.await(4,TimeUnit.SECONDS)); } catch (InterruptedException ex) { throw new RuntimeException(ex); }
                var bytes = exchange.getRequestURI().getPath().getBytes();
                exchange.sendResponseHeaders(200,bytes.length);
                try (var stream=exchange.getResponseBody()) { stream.write(bytes); }
            });
            server.start();
            String url="http://127.0.0.1:"+server.getAddress().getPort();
            var flow = split(n("f",PARALLEL,""),n("a",HTTP,"","url",url+"/first","method","GET"),
                    n("b",HTTP,"","url",url+"/second","method","GET"),n("t",JOIN,"{{a.output}}+{{b.output}}"));
            assertThrows(GraphEngine.ExecutionFailure.class,()->engine.run(flow,"X"));
            assertEquals("/first+/second",new GraphEngine(agent,null,url).run(flow,"X").output());
        } finally { server.stop(0); }
    }

    @Test void resumeSkipsCompletedStepsAndRejectsInvalidApproval() {
        var flow=split(n("f",APPROVAL,"核对 {{input}}"),n("a",INPUT,"补充编号"),
                n("b",TEMPLATE,"驳回"),n("t",TEMPLATE,"结果 {{input}}"));
        var wait=engine.run(flow,"A");
        assertTrue(wait.waiting());
        assertThrows(IllegalArgumentException.class,()->GraphEngine.Resume.forNode(wait.steps(),"f","maybe"));
        var reruns=new AtomicInteger();
        var context=RunContext.preview("A",wait.runId(),"",null);
        var next=engine.run(flow,context,List.of(),null,s->{if (s.id().equals("s")) reruns.incrementAndGet();},
                GraphEngine.Resume.forNode(wait.steps(),"f","yes"));
        assertTrue(next.waiting());
        assertEquals("补充编号",next.output());
        assertEquals(0,reruns.get());
        var end=engine.run(flow,context,List.of(),null,s->{},GraphEngine.Resume.forNode(next.steps(),"a","123"));
        assertEquals("结果 123",end.output());
        assertEquals(5,end.steps().size());
    }
}
