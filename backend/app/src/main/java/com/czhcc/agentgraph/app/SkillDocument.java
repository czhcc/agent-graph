package com.czhcc.agentgraph.app;

import org.springframework.web.multipart.MultipartFile;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.ZipInputStream;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static java.nio.charset.StandardCharsets.UTF_8;

// Only text is stored. ZIP entries never become filesystem paths or executable tools.
record SkillDocument(String name, String description, String markdown, String body, Map<String, String> resources) {
    private static final int MAX_FILE = 128 * 1024;
    private static final int MAX_TOTAL = 1024 * 1024;
    private static final String ENTRY = "SKILL.md";

    static SkillDocument parse(String source, Map<String, String> resources) {
        require(source != null && !source.isBlank() && validText(source), "请提供 UTF-8 格式的 SKILL.md，最大 128 KiB");
        String markdown = source.replaceFirst("^\uFEFF", "").replace("\r\n", "\n").strip();
        int end = markdown.indexOf("\n---\n", 4);
        require(markdown.startsWith("---\n") && end > 4 && end <= 16384,
                "请在正文前用两行 --- 包围 name 和 description，并填写正文");
        Map<?, ?> header;
        try {
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setMaxAliasesForCollections(0);
            options.setNestingDepthLimit(12);
            Object data = new Yaml(new SafeConstructor(options)).load(markdown.substring(4, end));
            header = data instanceof Map<?, ?> fields ? fields : Map.of();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Skill 的 YAML 头部格式错误，请检查缩进和重复字段");
        }
        String name = header.get("name") instanceof String s ? s.strip() : "";
        String description = header.get("description") instanceof String s ? s.strip() : "";
        require(name.matches("[\\p{L}0-9][\\p{L}0-9_-]{0,63}"), "name 须为 1 至 64 位文字、数字、短横线或下划线，且以文字或数字开头");
        require(!description.isEmpty() && description.length() <= 1024, "description 须为 1 至 1024 个字符");
        String body = markdown.substring(end + 5).strip();
        require(!body.isEmpty(), "请填写 Skill 正文");
        if (resources == null) resources = Map.of();
        require(resources.size() <= 64, "每个 Skill 最多 64 个参考文件");
        int total = markdown.getBytes(UTF_8).length;
        for (var resource : resources.entrySet()) {
            checkPath(resource.getKey());
            require(!ENTRY.equalsIgnoreCase(resource.getKey()) && validText(resource.getValue()), "参考文件无效或超过 128 KiB");
            total += resource.getValue().getBytes(UTF_8).length;
        }
        require(total <= MAX_TOTAL, "Skill 总大小不能超过 1 MiB");
        return new SkillDocument(name, description, markdown, body, Map.copyOf(resources));
    }

    private static boolean validText(String text) {
        return text != null && !text.contains("\0") && text.getBytes(UTF_8).length <= MAX_FILE;
    }

    private static void checkPath(String path) {
        require(path != null && path.length() <= 240 && !path.contains("\\") && !path.contains(":")
                && path.chars().noneMatch(Character::isISOControl)
                && Arrays.stream(path.split("/", -1)).noneMatch(p -> p.isBlank() || p.startsWith(".")),
                "参考文件必须使用相对路径，不允许隐藏文件或上级目录");
    }

    static List<SkillDocument> read(List<MultipartFile> uploads) {
        require(!uploads.isEmpty() && uploads.size() <= 20, "一次可导入 1 至 20 个文件");
        var result = new ArrayList<SkillDocument>();
        int total = 0, entries = 0;
        for (var upload : uploads) {
            String filename = Objects.toString(upload.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
            require(upload.getSize() <= MAX_TOTAL, "单个上传文件不能超过 1 MiB");
            try (var stream = upload.getInputStream()) {
                if (filename.endsWith(".md")) {
                    byte[] bytes = stream.readNBytes(MAX_FILE + 1);
                    total += bytes.length;
                    result.add(parse(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), Map.of()));
                } else {
                    require(filename.endsWith(".zip"), "仅支持 Markdown 和 ZIP 文件");
                    var files = new LinkedHashMap<String, String>();
                    try (var zip = new ZipInputStream(stream)) {
                        for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                            require(++entries <= 256, "ZIP 条目数超过 256");
                            byte[] bytes = zip.readNBytes(MAX_FILE + 1);
                            total += bytes.length;
                            require(bytes.length <= MAX_FILE && total <= MAX_TOTAL, "单个文件最大 128 KiB，解压后合计最大 1 MiB");
                            String path = entry.getName();
                            if (entry.isDirectory() || path.startsWith("__MACOSX/") || path.endsWith(".DS_Store")) continue;
                            checkPath(path);
                            String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                            require(files.putIfAbsent(path, text) == null, "ZIP 中存在重复路径");
                        }
                    }
                    unpack(files, result);
                }
            } catch (IOException ex) {
                throw new IllegalArgumentException("无法读取文件，请检查 ZIP 格式和 UTF-8 文本编码");
            }
            require(total <= MAX_TOTAL && result.size() <= 20, "每次最多导入 20 个 Skill，合计不超过 1 MiB");
        }
        return result;
    }

    private static void unpack(Map<String, String> files, List<SkillDocument> result) {
        var roots = files.keySet().stream().filter(p -> p.equals(ENTRY) || p.endsWith("/" + ENTRY))
                .map(p -> p.substring(0, p.length() - ENTRY.length())).toList();
        require(!roots.isEmpty() && roots.size() <= 20, "每个 ZIP 须包含 1 至 20 个 SKILL.md");
        for (String root : roots) {
            require(roots.stream().noneMatch(r -> !r.equals(root) && root.startsWith(r)), "Skill 目录不能互相嵌套");
            var resources = new LinkedHashMap<String, String>();
            files.forEach((path, text) -> {
                if (path.startsWith(root) && !path.equals(root + ENTRY)) resources.put(path.substring(root.length()), text);
            });
            result.add(parse(files.get(root + ENTRY), resources));
        }
    }
}
