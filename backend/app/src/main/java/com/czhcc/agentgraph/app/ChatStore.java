package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
class ChatStore {
    record Summary(UUID id, String kind, UUID workflowId, Integer revision, String workflowName,
                   UUID agentId, String agentName, String title,
                   int turnCount, Instant updatedAt) {
        Summary(Chat c) {
            this(c.id, c.agentId == null ? "WORKFLOW" : "AGENT", c.workflowId, c.revision, c.workflowName,
                    c.agentId, c.agentName, c.title, c.turnCount, c.updatedAt);
        }
    }

    record Message(UUID id, int turnNumber, String question, String answer, String intermediate, String status,
                   String mode, int contextSize, long elapsedMs, Instant createdAt) {
        Message(ChatTurn t) {
            this(t.id, t.turnNumber, t.question, t.answer, t.intermediate, t.waitingNode==null ? t.status : "WAITING", t.mode, t.contextSize, t.elapsedMs, t.createdAt);
        }
    }
    record History(Summary chat, List<Message> messages, boolean hasEarlier) {}
    record Detail(Message message, List<GraphEngine.Step> steps) {}
    @FunctionalInterface
    interface Task {
        GraphEngine.Result run(GraphEngine engine, GraphEngine.Observer observer);
    }
    record Job(Summary chat, Message message, Task task, GraphEngine.Resume resume) {}

    private final EntityManager em;
    private final WorkflowCatalog catalog;
    private final ObjectMapper mapper;
    private final AgentNode agent;

    ChatStore(EntityManager em, WorkflowCatalog catalog, ObjectMapper mapper, AgentNode agent) {
        this.em = em;
        this.catalog = catalog;
        this.mapper = mapper;
        this.agent = agent;
    }

    @Transactional(readOnly = true)
    public WorkflowCatalog.Page<Summary> list(String owner, int page) {
        require(page >= 0 && page <= 1000000, "页码无效");
        var rows = em.createQuery("from Chat where ownerName=:owner order by updatedAt desc, id", Chat.class)
                .setParameter("owner", owner).setFirstResult(page * 30).setMaxResults(31).getResultList();
        return new WorkflowCatalog.Page<>(rows.stream().limit(30).map(Summary::new).toList(), rows.size() > 30);
    }

    public History history(String owner, UUID id, Integer before) {
        var chat = owned(owner, id, false);
        expireStalled(chat);
        int last = before == null ? chat.turnCount : Math.min(chat.turnCount, before - 1);
        require(last > 0, "无效的消息序号");
        var messages = em.createQuery("""
                select id, turnNumber, question, answer, intermediate, case when waitingNode is null then status else 'WAITING' end, mode, contextSize, elapsedMs, createdAt
                from ChatTurn where chatId=:id and turnNumber between :first and :last order by turnNumber
                """, Message.class).setParameter("id", id).setParameter("first", Math.max(1, last - 29))
                .setParameter("last", last).getResultList();
        return new History(new Summary(chat), messages, last > 30);
    }

    public void delete(String owner, UUID id, int expectedTurn) {
        var chat = owned(owner, id, true);
        if (chat.turnCount != expectedTurn) {
            throw new WorkflowCatalog.Problem(CONFLICT, "对话已有新消息，请查看后再删除");
        }
        var last = lastTurn(chat);
        // Waiting turns are persisted checkpoints with no worker to interrupt.
        if (last.waitingNode == null && last.status.equals("RUNNING") && !stalled(last)) {
            throw new WorkflowCatalog.Problem(CONFLICT, "对话正在执行，请在本轮结束后删除");
        }
        em.createQuery("delete from ChatTurn where chatId=:id").setParameter("id", id).executeUpdate();
        em.remove(chat);
    }

    public Detail detail(String owner, UUID id, UUID turnId) {
        var chat = owned(owner, id, false);
        var turn = em.find(ChatTurn.class, turnId);
        if (turn == null || !id.equals(turn.chatId)) throw new WorkflowCatalog.Problem(NOT_FOUND, "找不到本轮对话");
        if (turn.turnNumber == chat.turnCount) expire(turn);
        return new Detail(new Message(turn), steps(turn));
    }

    public Job create(String owner, UUID workflowId, Integer revision, UUID agentId, String input) {
        checkInput(input);
        if (agentId != null) {
            require(workflowId == null && revision == null, "智能体和工作流只能选择一个");
            var direct = agent.bindDirect(agentId);
            var chat = new Chat(owner, agentId, direct.name(), input);
            em.persist(chat);
            return beginDirect(chat, direct, input, List.of());
        }
        require(workflowId != null && revision != null && revision > 0, "请选择已保存的工作流版本");
        var workflow = em.find(StoredWorkflow.class, workflowId);
        if (workflow == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "工作流不存在");
        if (workflow.archived) throw new WorkflowCatalog.Problem(CONFLICT, "请先取消工作流归档");
        var snapshot = catalog.read(workflowId, revision);
        var chat = new Chat(owner, snapshot, input);
        em.persist(chat);
        return begin(chat, snapshot.workflow(), input, List.of());
    }

    public Job append(String owner, UUID id, int expectedTurn, String input) {
        checkInput(input);
        var chat = owned(owner, id, true);
        if (chat.turnCount != expectedTurn || expireStalled(chat)) {
            throw new WorkflowCatalog.Problem(CONFLICT, "对话已更新或仍在运行，请重新打开后再发送");
        }
        if (chat.agentId != null) {
            var direct = agent.bindDirect(chat.agentId);
            chat.agentName = direct.name();
            return beginDirect(chat, direct, input, context(id));
        }
        return begin(chat, catalog.read(chat.workflowId, chat.revision).workflow(), input, context(id));
    }

    public Job resume(String owner, UUID id, UUID turnId, String nodeId, String reply) {
        var chat = owned(owner,id,true);
        var turn = em.find(ChatTurn.class,turnId,LockModeType.PESSIMISTIC_WRITE);
        if (turn==null || !turn.chatId.equals(id) || turn.turnNumber!=chat.turnCount ||
                turn.waitingNode==null || !turn.waitingNode.equals(nodeId)) {
            throw new WorkflowCatalog.Problem(CONFLICT,"该节点已处理或不在等待状态，请刷新对话");
        }
        var resume = GraphEngine.Resume.forNode(steps(turn),nodeId,reply);
        var workflow = catalog.read(chat.workflowId,chat.revision).workflow();
        turn.waitingNode=null;
        turn.answer="";
        chat.updatedAt=turn.updatedAt=Instant.now();
        return workflowJob(chat, turn, workflow, context(id), agent.bind(workflow), resume);
    }

    private List<AgentNode.Exchange> context(UUID id) {
        // Retrieve only successful pairs. Failed replies are diagnostic text, never model context.
        var recent = em.createQuery("""
                select question, answer from ChatTurn where chatId=:id and status='SUCCEEDED'
                order by turnNumber desc
                """, AgentNode.Exchange.class).setParameter("id", id).setMaxResults(10).getResultList();
        var context = new ArrayList<AgentNode.Exchange>();
        int remaining = 32000;
        for (var pair : recent) {
            remaining -= pair.question().length() + pair.answer().length();
            if (remaining < 0) break;
            context.addFirst(pair);
        }
        return context;
    }

    private Job begin(Chat chat, Workflow workflow, String input, List<AgentNode.Exchange> history) {
        var bindings = agent.bind(workflow);
        var turn = new ChatTurn(chat, input, bindings.mode(), history.size());
        em.persist(turn);
        return workflowJob(chat, turn, workflow, history, bindings, null);
    }

    private Job workflowJob(Chat chat, ChatTurn turn, Workflow workflow, List<AgentNode.Exchange> history,
                            AgentNode.Bindings bindings, GraphEngine.Resume resume) {
        var message = new Message(turn);
        var context = new RunContext(turn.question, turn.id.toString(), chat.ownerName, chat.workflowId,
                chat.id, turn.turnNumber, conversation(chat));
        return new Job(new Summary(chat), message, (engine, observer) -> engine.run(workflow,
                context, history, bindings, observer, resume), resume);
    }

    private Job beginDirect(Chat chat, AgentNode.Direct direct, String input, List<AgentNode.Exchange> history) {
        var turn = new ChatTurn(chat, input, direct.mode(), history.size());
        em.persist(turn);
        var message = new Message(turn);
        return new Job(new Summary(chat), message, (engine, observer) -> engine.runAgent(direct,
                input, message.id().toString(), history, observer), null);
    }

    private static void checkInput(String input) {
        require(input != null && !input.isBlank() && input.length() <= 8000, "消息须为 1 至 8000 个字符");
    }

    private Chat owned(String owner, UUID id, boolean lock) {
        var chat = em.find(Chat.class, id, lock ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE);
        if (chat == null || !owner.equals(chat.ownerName)) throw new WorkflowCatalog.Problem(NOT_FOUND, "对话不存在");
        return chat;
    }

    private ChatTurn lastTurn(Chat chat) {
        return em.createQuery("from ChatTurn where chatId=:id and turnNumber=:n", ChatTurn.class)
                .setParameter("id", chat.id).setParameter("n", chat.turnCount).getSingleResult();
    }

    // The model has a 45s deadline per node. An interrupted process cannot leave a chat locked forever.
    private boolean expireStalled(Chat chat) {
        var last = lastTurn(chat);
        expire(last);
        return last.status.equals("RUNNING");
    }

    private void expire(ChatTurn turn) {
        if (!stalled(turn)) return;
        em.refresh(turn, LockModeType.PESSIMISTIC_WRITE);
        if (stalled(turn)) {
            var trace = steps(turn);
            finish(turn, trace, "执行中断，请重新发送。", "FAILED");
        }
    }

    private boolean stalled(ChatTurn turn) {
        return turn.waitingNode==null && turn.status.equals("RUNNING") && turn.updatedAt.isBefore(Instant.now().minusSeconds(120));
    }

    private List<GraphEngine.Step> steps(ChatTurn turn) {
        return Arrays.asList(mapper.readValue(turn.trace, GraphEngine.Step[].class));
    }

    // A short transaction per transition keeps DB locks and connections out of model calls.
    public Detail progress(UUID id, List<GraphEngine.Step> trace, String answer, String status) {
        var turn = em.find(ChatTurn.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (turn.waitingNode!=null || !turn.status.equals("RUNNING")) throw new IllegalStateException("本轮对话已结束");
        finish(turn, trace, answer, status);
        return new Detail(new Message(turn), status.equals("FAILED") ? steps(turn) : trace);
    }

    private Map<String,String> conversation(Chat chat) {
        return chat.variableState==null ? new HashMap<>() : mapper.readValue(chat.variableState,
                new tools.jackson.core.type.TypeReference<HashMap<String,String>>(){});
    }

    // Commit together with the successful turn. Waiting turns restore from step changes instead.
    private void commitVariables(ChatTurn turn, List<GraphEngine.Step> trace) {
        var updates=new LinkedHashMap<String,String>();
        for (var step:trace) {
            if (step.changes()==null || !step.status().equals("SUCCEEDED")) continue;
            String prefix=step.id().substring(0,step.id().lastIndexOf('/')+1);
            for (var change:step.changes()) {
                if (change.key().startsWith("conversation.") && !change.operation().equals("INIT"))
                    updates.put(prefix+change.key(),change.after());
            }
        }
        if (updates.isEmpty()) return;
        var chat=em.find(Chat.class,turn.chatId);
        var values=conversation(chat);
        values.putAll(updates);
        chat.variableState=mapper.writeValueAsString(values);
    }

    private void finish(ChatTurn turn, List<GraphEngine.Step> trace, String answer, String status) {
        if (status.equals("SUCCEEDED")) commitVariables(turn,trace);
        if (status.equals("FAILED")) {
            trace = trace.stream().map(last -> !last.status().equals("RUNNING") ? last :
                    new GraphEngine.Step(last.id(),last.label(),last.type(),last.input(),"","",
                            Duration.between(turn.updatedAt,Instant.now()).toMillis(),"FAILED",last.model(),
                            last.toolCalls(),last.skillLoads(),last.agent(),
                            last.events()==null ? List.of() : last.events().stream().map(RuntimeTrace.Event::settled).toList())).toList();
        }
        if (status.equals("WAITING")) {
            turn.waitingNode = trace.getLast().id();
            status = "RUNNING";
        }
        turn.trace = mapper.writeValueAsString(trace);
        turn.intermediate = trace.stream()
                .filter(s -> s.type()==Workflow.Type.OUTPUT && s.status().equals("SUCCEEDED"))
                .map(GraphEngine.Step::output).collect(java.util.stream.Collectors.joining("\n"));
        turn.answer = answer;
        turn.status = status;
        turn.updatedAt = Instant.now();
        turn.elapsedMs = Duration.between(turn.createdAt, turn.updatedAt).toMillis();
    }
}
