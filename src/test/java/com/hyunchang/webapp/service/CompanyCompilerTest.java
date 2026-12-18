package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CompanyCompilerTest {
    final CompanyCompiler compiler = new CompanyCompiler();

    String json(String body) {
        return "{\"title\":\"거리와 시간\",\"description\":\"사용 안내\",\"resultLabel\":\"결과\","
                + body
                + "}";
    }

    final String calc =
            "\"kind\":\"calculator\",\"items\":[\"거리\",\"시간\"],\"formula\":[\"/\",\"x0\",\"x1\"],\"cases\":[[[10,2],5],[[3,1],3]]";

    @Test
    void compilesAndEmbedsVerifiedSource() {
        var a = compiler.compile(json(calc));
        assertEquals("거리와 시간", a.title());
        assertTrue(a.html().startsWith("<!doctype html>"));
        assertTrue(a.html().contains("function compute(spec,input)"));
        assertTrue(a.html().contains("\"formula\":[\"/\",\"x0\",\"x1\"]"));
        assertFalse(a.html().contains("{{SPEC}}"));
        assertTrue(a.testSummary().contains("2건"));
        assertTrue(compiler.prompt("요일", "apps", null, null).contains("요일"));
    }

    @Test
    void allToolTypes() {
        compiler.compile(
                json(
                        "\"kind\":\"search\",\"items\":[[\"JAVA\",\"입문\"]],\"cases\":[[\"java\",1],[\"앱\",0]]"));
        compiler.compile(
                json(
                        "\"kind\":\"checklist\",\"items\":[\"약속\"],\"cases\":[[[false],0],[[true],1]]"));
        var result =
                compiler.compile(
                        json(
                                "\"kind\":\"text\",\"items\":[\"trim\",\"chars\"],\"cases\":[[\" 🙂 \",\"1\"],[\"</script>\",\"9\"]]"));
        assertFalse(result.html().contains("\"</script>\""));
    }

    @Test
    void rejectsBrokenAndUntrustedArtifacts() {
        for (String bad :
                new String[] {
                    calc.replace("10,2", "10,0"),
                    calc.replace("10,2", "8,2"),
                    calc.replace("x0", "x2"),
                    calc.replace("거리", "<script>"),
                    calc + ",\"script\":\"alert(1)\"",
                    calc.replace("3,1", "10,2"),
                    calc.replace("calculator", "unsupported"),
                    calc.replace("\"/\"", "\"eval\"")
                }) assertThrows(IllegalArgumentException.class, () -> compiler.compile(json(bad)));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile("not source"));
    }
}
