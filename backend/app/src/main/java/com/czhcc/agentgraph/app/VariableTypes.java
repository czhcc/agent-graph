package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.*;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.*;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;

final class VariableTypes {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private static final Set<String> RESERVED = Set.of("input","output","branch");

    static void checkName(String name) {
        require(name!=null && name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,47}") && !RESERVED.contains(name),
                "变量名须以字母开头，最多 48 位，不能使用 input、output 或 branch");
    }

    static Map<String,Variable> definitions(List<Variable> variables) {
        require(variables.size()<=64,"最多定义 64 个工作流和会话变量");
        var result=new LinkedHashMap<String,Variable>();
        for (var v : variables) {
            require(v!=null && ("vars".equals(v.scope()) || "conversation".equals(v.scope())),"变量作用域无效");
            checkName(v.name());
            require(v.description()==null || v.description().length()<=240,"变量描述过长");
            require(result.putIfAbsent(v.key(),v)==null,"变量重复："+v.key());
            normalize(v.type(),v.defaultValue());
        }
        return result;
    }

    static String normalize(String type, String raw) {
        require(type!=null && raw!=null && raw.length()<=16000,"请填写变量类型和值，每个值最多 16000 字符");
        try {
            String value=switch(type) {
                case "String" -> raw;
                case "Boolean" -> {
                    if (!raw.equals("true") && !raw.equals("false")) throw new IllegalArgumentException();
                    yield raw;
                }
                case "Number" -> decimal(new BigDecimal(raw.strip()));
                case "Object","Array" -> {
                    JsonNode node=JSON.readTree(raw);
                    if (type.equals("Array") ? !node.isArray() : !node.isObject()) throw new IllegalArgumentException();
                    yield JSON.writeValueAsString(node);
                }
                default -> throw new IllegalArgumentException();
            };
            if (value.length()>16000) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("变量值不符合类型或长度限制："+type);
        }
    }

    private static String decimal(BigDecimal number) {
        require(Math.abs((long)number.scale())<=4000 && number.precision()<=4000,"数字超出范围");
        return number.stripTrailingZeros().toPlainString();
    }

    static void checkAssignment(Assignment rule, Map<String,Variable> declarations) {
        require(rule!=null && rule.target()!=null && declarations.containsKey(rule.target()),"请选择已定义的工作流或会话变量");
        var target=declarations.get(rule.target());
        require(rule.operation()!=null && switch(rule.operation()) {
            case "SET","CLEAR","RESET" -> true;
            case "ADD" -> target.type().equals("Number");
            case "APPEND" -> target.type().equals("Array") || target.type().equals("String");
            default -> false;
        },"不支持该赋值操作："+rule.target());
        require(rule.value()!=null && rule.value().length()<=4000,"赋值模板最多 4000 字符");
        if (!Variables.REF.matcher(rule.value()).find()) {
            if (rule.operation().equals("SET") || rule.operation().equals("ADD"))
                normalize(target.type(),rule.value());
        }
    }

    static String apply(Variable target, String operation, String before, String operand) {
        try {
            if (operation.equals("CLEAR")) return null;
            var raw=switch(operation) {
                case "SET" -> operand;
                case "RESET" -> target.defaultValue();
                case "ADD" -> decimal(new BigDecimal(Objects.requireNonNullElse(before,"0"))
                        .add(new BigDecimal(normalize("Number",operand))));
                case "APPEND" -> target.type().equals("String") ? Objects.toString(before,"")+operand
                        : append(before,operand);
                default -> throw new IllegalArgumentException();
            };
            return normalize(target.type(),raw);
        } catch (RuntimeException ex) {
            throw new Variables.Problem("变量 "+target.key()+" 赋值失败，请检查 "+target.type()+" 类型和长度");
        }
    }

    private static String append(String before, String operand) {
        var array=before==null ? JSON.createArrayNode() : (tools.jackson.databind.node.ArrayNode)JSON.readTree(before);
        try {
            if (operand.isBlank()) array.add(operand);
            else array.add(JSON.readTree(operand));
        } catch (RuntimeException ex) { array.add(operand); }
        return JSON.writeValueAsString(array);
    }
}
