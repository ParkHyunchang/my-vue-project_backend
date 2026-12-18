package com.hyunchang.webapp.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** A data-only application language. Model output never becomes executable script. */
@Component
public class CompanyCompiler {
    private static final ObjectMapper JSON =
            new ObjectMapper()
                    .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public record Artifact(String title, String html, String testSummary) {}

    private static String resource(String name) {
        try {
            return new ClassPathResource("company/" + name)
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("도구 빌드 리소스 누락", e);
        }
    }

    public String prompt(String brief, String target, String previousSource, String failure) {
        return resource("build.md")
                + "\n대상: "
                + target
                + "\n요구사항 데이터:\n"
                + brief
                + "\n이전 소스(원래 기능과 테스트를 보존):\n"
                + Objects.toString(previousSource, "")
                + "\n수정할 검증 결과: "
                + Objects.toString(failure, "");
    }

    public Artifact compile(String source) {
        try {
            require(source != null && source.length() <= 30000, "결과 크기 초과");
            String raw =
                    source.trim()
                            .replaceFirst("^\\x60{3}(?:json)?\\s*", "")
                            .replaceFirst("\\s*\\x60{3}$", "");
            JsonNode root = JSON.readTree(raw);
            require(root != null && root.isObject(), "JSON 객체가 필요합니다");
            String kind = text(root.get("kind"), 20);
            require(!kind.equals("unsupported"), "지원하지 않는 업무입니다. 범위를 변경해 주세요.");
            String title = text(root.get("title"), 64);
            text(root.get("description"), 360);
            text(root.get("resultLabel"), 48);
            Set<String> keys =
                    new HashSet<>(
                            Set.of(
                                    "kind",
                                    "title",
                                    "description",
                                    "resultLabel",
                                    "cases",
                                    "items"));
            if (kind.equals("calculator")) keys.add("formula");
            root.fieldNames().forEachRemaining(k -> require(keys.contains(k), "지원하지 않는 소스 필드"));
            JsonNode items = root.path("items");
            require(items.isArray() && !items.isEmpty() && items.size() <= 60, "항목은 1~60개입니다");
            switch (kind) {
                case "calculator" -> {
                    require(items.size() <= 12, "입력칸은 12개까지 가능합니다");
                    items.forEach(v -> text(v, 60));
                }
                case "text" -> {
                    require(items.size() <= 12, "가공 단계 초과");
                    items.forEach(
                            v ->
                                    require(
                                            Set.of(
                                                            "trim",
                                                            "lower",
                                                            "upper",
                                                            "lines",
                                                            "unique",
                                                            "sort",
                                                            "compact",
                                                            "chars",
                                                            "words",
                                                            "removeSpaces",
                                                            "reverse")
                                                    .contains(text(v, 20)),
                                            "지원하지 않는 텍스트 연산"));
                }
                case "checklist" -> items.forEach(v -> text(v, 150));
                case "search" ->
                        items.forEach(
                                v -> {
                                    require(v.isArray() && v.size() == 2, "검색은 제목과 설명 쌍으로 작성하세요");
                                    text(v.get(0), 80);
                                    text(v.get(1), 400);
                                });
                default -> throw new IllegalArgumentException("지원하지 않는 기능 유형입니다");
            }
            JsonNode cases = root.path("cases");
            require(cases.isArray() && cases.size() >= 2 && cases.size() <= 8, "검증 예시 2~8개가 필요합니다");
            Set<String> seen = new HashSet<>();
            for (JsonNode example : cases) {
                require(example.isArray() && example.size() == 2, "검증 형식 오류");
                JsonNode input = example.get(0), expected = example.get(1);
                require(seen.add(input.toString()), "서로 다른 입력이 필요합니다");
                boolean pass =
                        switch (kind) {
                            case "calculator" -> {
                                require(
                                        input.isArray() && input.size() == items.size(),
                                        "계산 입력 개수 오류");
                                input.forEach(CompanyCompiler::number);
                                double actual = eval(root.path("formula"), input, 0);
                                yield Math.abs(actual - number(expected)) < 0.000001;
                            }
                            case "checklist" -> {
                                require(
                                        input.isArray() && input.size() == items.size(),
                                        "체크 입력 개수 오류");
                                int n = 0;
                                for (var v : input) {
                                    require(v.isBoolean(), "체크 항목은 불리언만 허용");
                                    if (v.booleanValue()) n++;
                                }
                                yield number(expected) == n;
                            }
                            case "search" -> {
                                String q = sample(input).strip().toLowerCase(Locale.ROOT);
                                int n = 0;
                                for (var v : items)
                                    if ((v.get(0).textValue() + " " + v.get(1).textValue())
                                            .toLowerCase(Locale.ROOT)
                                            .contains(q)) n++;
                                yield number(expected) == n;
                            }
                            default -> transform(sample(input), items).equals(sample(expected));
                        };
                require(pass, "기능 예시 " + seen.size() + "번의 결과가 예상과 다릅니다");
            }
            String spec =
                    JSON.writeValueAsString(root)
                            .replace("&", "\\u0026")
                            .replace("<", "\\u003c")
                            .replace(">", "\\u003e");
            String html =
                    resource("tool.html")
                            .replace("{{TITLE}}", HtmlUtils.htmlEscape(title, "UTF-8"));
            int split = html.lastIndexOf("{{SPEC}}");
            html = html.substring(0, split) + spec + html.substring(split + 8);
            return new Artifact(title, html, "소스 구조 및 기능 예시 " + seen.size() + "건 통과");
        } catch (IOException e) {
            throw new IllegalArgumentException("올바른 JSON 소스를 작성하세요");
        }
    }

    private static String sample(JsonNode v) {
        require(v != null && v.isTextual() && v.textValue().length() <= 500, "예시는 500자 이하 문자열입니다");
        return v.textValue();
    }

    private static String text(JsonNode node, int max) {
        require(
                node != null
                        && node.isTextual()
                        && !node.textValue().isBlank()
                        && node.textValue().length() <= max,
                "항목 이름 또는 설명 오류");
        String value = node.textValue();
        require(
                !value.contains("<")
                        && !value.contains(">")
                        && !value.contains("://")
                        && !value.contains("\u0000"),
                "태그와 외부 주소를 제거하세요");
        return value;
    }

    private static double number(JsonNode n) {
        require(n != null && n.isNumber() && Math.abs(n.doubleValue()) <= 1e15, "숫자 범위 오류");
        return n.doubleValue();
    }

    private static double eval(JsonNode expr, JsonNode args, int depth) {
        require(depth <= 16, "계산식 깊이 초과");
        if (expr.isNumber()) return number(expr);
        if (expr.isTextual() && expr.asText().matches("x([0-9]|1[01])"))
            return number(args.get(Integer.parseInt(expr.asText().substring(1))));
        require(expr.isArray() && expr.size() == 3, "계산식은 이항 연산입니다");
        double a = eval(expr.get(1), args, depth + 1), b = eval(expr.get(2), args, depth + 1);
        double value =
                switch (expr.get(0).asText()) {
                    case "+" -> a + b;
                    case "-" -> a - b;
                    case "*" -> a * b;
                    case "/" -> a / b;
                    case "max" -> Math.max(a, b);
                    case "min" -> Math.min(a, b);
                    case "pow" -> Math.pow(a, b);
                    default -> throw new IllegalArgumentException("연산자 오류");
                };
        require(Double.isFinite(value) && Math.abs(value) <= 1e15, "0으로 나누기 또는 계산 범위 초과");
        return value;
    }

    private static String transform(String v, JsonNode ops) {
        for (var op : ops)
            v =
                    switch (op.asText()) {
                        case "trim" -> v.strip();
                        case "lower" -> v.toLowerCase(Locale.ROOT);
                        case "upper" -> v.toUpperCase(Locale.ROOT);
                        case "lines" ->
                                Integer.toString(v.isEmpty() ? 0 : v.split("\n", -1).length);
                        case "unique" ->
                                String.join(
                                        "\n",
                                        new LinkedHashSet<>(Arrays.asList(v.split("\n", -1))));
                        case "sort" ->
                                String.join(
                                        "\n", Arrays.stream(v.split("\n", -1)).sorted().toList());
                        case "compact" -> v.strip().replaceAll("(?U)\\s+", " ");
                        case "removeSpaces" -> v.replaceAll("(?U)\\s+", "");
                        case "chars" -> Integer.toString(v.codePointCount(0, v.length()));
                        case "words" ->
                                Integer.toString(
                                        v.isBlank() ? 0 : v.strip().split("(?U)\\s+").length);
                        case "reverse" -> new StringBuilder(v).reverse().toString();
                        default -> throw new IllegalArgumentException("연산 오류");
                    };
        return v;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
