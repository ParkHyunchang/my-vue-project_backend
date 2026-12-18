package com.hyunchang.webapp.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyBuildDtos.*;
import com.hyunchang.webapp.entity.CompanyBuild;
import com.hyunchang.webapp.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Short transactions only. No model, compiler, HTTP or filesystem work under row locks. */
@Service
public class CompanyBuildStore {
    private final CompanyBuildRepository builds;
    private final CompanyTaskRepository tasks;
    private final ObjectMapper mapper;
    private final boolean configured;
    private final String workerOwner;

    public CompanyBuildStore(
            CompanyBuildRepository builds,
            CompanyTaskRepository tasks,
            ObjectMapper mapper,
            @Value("${COMPANY_BUILD_ENABLED:false}") boolean enabled,
            @Value("${COMPANY_WORKER_OWNER:}") String owner) {
        this.builds = builds;
        this.tasks = tasks;
        this.mapper = mapper;
        this.configured = enabled;
        this.workerOwner = owner;
    }

    public boolean enabled() {
        return configured && workerOwner != null && !workerOwner.isBlank();
    }

    public String workerOwner() {
        return workerOwner;
    }

    private boolean available(String owner) {
        return enabled() && Objects.equals(owner, workerOwner);
    }

    @Transactional(readOnly = true)
    public View view(String owner, Long id) {
        ownedTask(owner, id);
        return builds.findByTaskIdAndOwnerId(id, owner)
                .map(b -> view(b, owner))
                .orElse(
                        new View(
                                "NONE",
                                null,
                                0,
                                null,
                                null,
                                null,
                                null,
                                null,
                                List.of(),
                                available(owner)));
    }

    private void ownedTask(String owner, Long id) {
        if (tasks.findById(id).filter(t -> Objects.equals(owner, t.getOwnerId())).isEmpty())
            throw error(HttpStatus.NOT_FOUND, "업무를 찾을 수 없습니다.");
    }

    @Transactional
    public View action(String owner, Long id, Action input) {
        var task =
                tasks.lockOwned(id, owner)
                        .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "업무를 찾을 수 없습니다."));
        if (!Objects.equals(owner, workerOwner))
            throw error(HttpStatus.FORBIDDEN, "자동 개발 실행 대상으로 설정된 계정이 아닙니다.");
        if (!Boolean.TRUE.equals(input.confirm())
                || input.version() == null
                || !Set.of("apps", "tools").contains(input.target()))
            throw error(HttpStatus.BAD_REQUEST, "명시적 동의와 게시 대상을 확인하세요.");
        if (!"STOP".equals(input.action()) && !available(owner))
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "자동 개발 실행이 설정되지 않았습니다.");
        CompanyBuild b;
        if ("START".equals(input.action())) {
            if (task.getVersion() != input.version())
                throw error(HttpStatus.CONFLICT, "최신 업무를 확인하세요.");
            if (!"APPROVED".equals(task.getStatus()))
                throw error(HttpStatus.BAD_REQUEST, "승인된 업무만 자동 개발할 수 있습니다.");
            if (builds.existsById(id))
                throw error(HttpStatus.CONFLICT, "이미 개발 원장이 있습니다. 현재 상태를 확인하세요.");
            b = new CompanyBuild();
            b.setTaskId(id);
            b.setOwnerId(owner);
            b.setTarget(input.target());
            b.setTitle("자동 개발 서비스");
            b.setHistory("[]");
            try {
                var p = mapper.readTree(task.getPayload());
                var snapshot = mapper.createObjectNode();
                for (var field : List.of("steps", "directions", "revisionBrief"))
                    if (p.has(field)) snapshot.set(field, p.get(field));
                b.setBrief(
                        task.getTitle()
                                + "\n"
                                + task.getBrief()
                                + "\n"
                                + mapper.writeValueAsString(snapshot));
            } catch (Exception e) {
                throw error(HttpStatus.CONFLICT, "승인 기획을 읽을 수 없습니다.");
            }
            b.setInstruction(input.instruction());
            b.setStatus("QUEUED");
            append(b, "대표가 자동 개발과 공개 게시를 승인했습니다.");
            task.setUpdatedAt(Instant.now());
            tasks.saveAndFlush(task);
        } else {
            b =
                    builds.lockOwned(id, owner)
                            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "개발 원장을 찾을 수 없습니다."));
            if (b.getVersion() != input.version() || !b.getTarget().equals(input.target()))
                throw error(HttpStatus.CONFLICT, "최신 개발 상태와 게시 대상을 확인하세요.");
            if ("STOP".equals(input.action())) {
                b.setStatus("STOPPED");
                b.setLease(null);
                append(b, "중단을 요청했습니다. 실행 중 응답은 폐기하며 게시물 삭제는 실행기 동기화 후 반영됩니다.");
            } else if (("RETRY".equals(input.action())
                            && Set.of("FAILED", "STOPPED").contains(b.getStatus()))
                    || ("UPDATE".equals(input.action()) && "LIVE".equals(b.getStatus()))) {
                if (!"APPROVED".equals(task.getStatus()))
                    throw error(HttpStatus.CONFLICT, "업무 승인을 다시 확인하세요.");
                if ("UPDATE".equals(input.action())
                        && (input.instruction() == null || input.instruction().isBlank()))
                    throw error(HttpStatus.BAD_REQUEST, "추가 개발 요구사항을 입력하세요.");
                if (input.instruction() != null && !input.instruction().isBlank())
                    b.setInstruction(input.instruction());
                b.setInfrastructureRetries(0);
                b.setCompilationRepairs(0);
                b.setOperationalRepairs(0);
                b.setLease(null);
                b.setStatus("QUEUED");
                append(b, "대표 요청으로 개발을 다시 대기합니다. 기존 게시물은 새 배포 전 유지됩니다.");
            } else throw error(HttpStatus.CONFLICT, "현재 상태에서 요청할 수 없는 작업입니다.");
        }
        return view(builds.saveAndFlush(b), owner);
    }

    @Transactional
    public Job claim() {
        if (!enabled()) return null;
        var rows = builds.lockQueued(workerOwner, PageRequest.of(0, 1));
        if (rows.isEmpty()) return null;
        var b = rows.getFirst();
        String failure = "REPAIRING".equals(b.getStatus()) ? b.getSummary() : null;
        b.setLease(UUID.randomUUID().toString());
        b.setStatus("BUILDING");
        append(b, "승인 기획에 따라 개발 모델을 생성하고 있습니다.");
        builds.saveAndFlush(b);
        return new Job(
                b.getTaskId(),
                b.getOwnerId(),
                b.getLease(),
                b.getTarget(),
                b.getBrief() + "\n추가 요구사항:\n" + Objects.toString(b.getInstruction(), ""),
                b.getSource(),
                failure);
    }

    @Transactional(readOnly = true)
    public boolean active(Job job) {
        return builds.findByTaskIdAndOwnerId(job.taskId(), job.owner())
                .filter(
                        b ->
                                Objects.equals(b.getLease(), job.lease())
                                        && Set.of("BUILDING", "TESTING").contains(b.getStatus()))
                .isPresent();
    }

    @Transactional
    public boolean testing(Job job, String source) {
        var b = current(job);
        if (b == null) return false;
        if (source == null || source.length() > 200000) {
            fail(b, "모델 응답 크기나 형식을 확인할 수 없습니다.", false);
            return false;
        }
        b.setSource(source);
        b.setStatus("TESTING");
        append(b, "생성 모델의 구조와 기능을 격리 검사합니다.");
        builds.saveAndFlush(b);
        return true;
    }

    @Transactional
    public boolean artifact(Job job, String title, String html, String tests) {
        var b = current(job);
        if (b == null) return false;
        if (html == null || html.length() > 1000000 || tests == null || tests.isBlank()) {
            fail(b, "검증된 게시 결과를 만들지 못했습니다.", true);
            return false;
        }
        String published = html + "\n<!-- build-generation:" + job.lease() + " -->";
        try {
            b.setSha256(
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(published.getBytes(StandardCharsets.UTF_8))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        b.setHtml(published);
        b.setTitle(title);
        b.setTestSummary(tests);
        b.setStatus("DEPLOYING");
        append(b, "격리 기능 검사를 통과했습니다. 실행기의 게시 및 접속 검증을 기다립니다.");
        builds.saveAndFlush(b);
        return true;
    }

    @Transactional
    public void failure(Job job, boolean repairable) {
        var b = current(job);
        if (b != null)
            fail(b, repairable ? "생성 모델 검사에 실패했습니다." : "모델 생성 또는 실행 한도를 확인할 수 없습니다.", repairable);
    }

    @Transactional
    public void compilerFailure(Job job, String message) {
        var b = current(job);
        if (b == null) return;
        String reason = "지원된 모델 구조와 값 범위를 확인하세요.";
        if (message != null) {
            if (message.matches("기능 예시 [1-8]번의 결과가 예상과 다릅니다")) reason = message;
            else if (Set.of(
                            "결과 크기 초과",
                            "JSON 객체가 필요합니다",
                            "지원하지 않는 업무입니다. 범위를 변경해 주세요.",
                            "지원하지 않는 소스 필드",
                            "항목은 1~60개입니다",
                            "입력칸은 12개까지 가능합니다",
                            "가공 단계 초과",
                            "지원하지 않는 텍스트 연산",
                            "검색은 제목과 설명 쌍으로 작성하세요",
                            "지원하지 않는 기능 유형입니다",
                            "검증 예시 2~8개가 필요합니다",
                            "검증 형식 오류",
                            "서로 다른 입력이 필요합니다",
                            "계산 입력 개수 오류",
                            "체크 입력 개수 오류",
                            "체크 항목은 불리언만 허용",
                            "올바른 JSON 소스를 작성하세요",
                            "예시는 500자 이하 문자열입니다",
                            "항목 이름 또는 설명 오류",
                            "태그와 외부 주소를 제거하세요",
                            "숫자 범위 오류",
                            "계산식 깊이 초과",
                            "계산식은 이항 연산입니다",
                            "연산자 오류",
                            "0으로 나누기 또는 계산 범위 초과",
                            "연산 오류")
                    .contains(message)) reason = message;
        }
        fail(b, reason, true);
    }

    private void fail(CompanyBuild b, String message, boolean repairable) {
        if (repairable && b.getCompilationRepairs() < 1) {
            b.setCompilationRepairs(b.getCompilationRepairs() + 1);
            b.setStatus("REPAIRING");
            append(b, message + " 자동 재작업을 한 번 시도합니다.");
        } else {
            b.setStatus("FAILED");
            append(b, message + " 자동 반복을 중단했습니다. 기존 게시물이 있으면 유지되며 점검이 필요합니다.");
        }
        b.setLease(null);
        builds.saveAndFlush(b);
    }

    private CompanyBuild current(Job job) {
        var b = builds.lockOwned(job.taskId(), job.owner()).orElse(null);
        return b != null
                        && Objects.equals(job.lease(), b.getLease())
                        && Set.of("BUILDING", "TESTING").contains(b.getStatus())
                ? b
                : null;
    }

    @Transactional
    public void recoverExpired() {
        if (!enabled()) return;
        for (var b : builds.lockExpired(workerOwner, Instant.now().minus(Duration.ofMinutes(15))))
            fail(b, "이전 실행의 완료 여부를 확인할 수 없습니다.", false);
    }

    @Transactional(readOnly = true)
    public List<Manifest> manifests(String owner) {
        requireWorker(owner);
        return builds
                .findByOwnerIdAndStatusIn(owner, List.of("DEPLOYING", "LIVE", "STOPPED"))
                .stream()
                .map(
                        b ->
                                new Manifest(
                                        b.getTaskId(),
                                        b.getTarget(),
                                        b.getStatus(),
                                        b.getSha256(),
                                        b.getTitle(),
                                        "STOPPED".equals(b.getStatus()) ? null : b.getHtml()))
                .toList();
    }

    @Transactional
    public void result(String owner, Long id, Result result) {
        requireWorker(owner);
        var b =
                builds.lockOwned(id, owner)
                        .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "개발 원장을 찾을 수 없습니다."));
        if (!Objects.equals(b.getSha256(), result.sha256()) || b.getSha256() == null)
            throw error(HttpStatus.CONFLICT, "이전 게시 결과는 반영할 수 없습니다.");
        if ("STOPPED".equals(b.getStatus())) return;
        if (!Set.of("DEPLOYING", "LIVE").contains(b.getStatus()))
            throw error(HttpStatus.CONFLICT, "현재 게시 상태를 다시 확인하세요.");
        if ("LIVE".equals(b.getStatus())
                && "OK".equals(result.status())
                && "PASS".equals(result.code())) {
            builds.touchCheckedAt(id, owner, Instant.now());
            return;
        }
        b.setCheckedAt(Instant.now());
        if ("OK".equals(result.status()) && "PASS".equals(result.code())) {
            boolean first = !"LIVE".equals(b.getStatus());
            b.setInfrastructureRetries(0);
            b.setStatus("LIVE");
            if (first) append(b, "게시 파일 해시와 접속·기능 검증을 통과했습니다.");
        } else if (!"FUNCTION".equals(result.code())) {
            if (b.getInfrastructureRetries() < 1) {
                b.setInfrastructureRetries(b.getInfrastructureRetries() + 1);
                b.setStatus("DEPLOYING");
                append(
                        b,
                        "게시 환경 오류(" + result.code() + ")를 같은 검증 파일로 한 번 재확인합니다. AI를 다시 호출하지 않습니다.");
            } else {
                b.setStatus("FAILED");
                append(b, "게시 환경 오류가 반복되었습니다. 기존 서비스 유지 및 저장소·접속 환경 점검이 필요합니다.");
            }
        } else {
            if (b.getOperationalRepairs() < 1) {
                b.setOperationalRepairs(b.getOperationalRepairs() + 1);
                b.setCompilationRepairs(0);
                b.setLease(null);
                b.setStatus("REPAIRING");
                append(b, "운영 검사 오류(" + result.code() + ")로 자동 재작업을 한 번 시도합니다.");
            } else {
                b.setStatus("FAILED");
                b.setLease(null);
                append(b, "운영 검사 오류가 반복되어 자동 수정을 중단했습니다. 이전 서비스 유지 및 점검이 필요합니다.");
            }
        }
        builds.saveAndFlush(b);
    }

    private void requireWorker(String owner) {
        if (!Objects.equals(owner, workerOwner) || workerOwner == null || workerOwner.isBlank())
            throw error(HttpStatus.FORBIDDEN, "실행기 소유자가 일치하지 않습니다.");
    }

    private List<Event> history(CompanyBuild b) {
        try {
            return mapper.readValue(b.getHistory(), new TypeReference<List<Event>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Invalid build history", e);
        }
    }

    private void append(CompanyBuild b, String summary) {
        var h = new ArrayList<>(history(b));
        var now = Instant.now();
        h.add(new Event(now, b.getStatus(), summary));
        while (h.size() > 200) h.remove(1);
        try {
            b.setHistory(mapper.writeValueAsString(h));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        b.setSummary(summary);
        b.setUpdatedAt(now);
    }

    private View view(CompanyBuild b, String owner) {
        return new View(
                b.getStatus(),
                b.getTarget(),
                b.getVersion(),
                b.getSummary(),
                b.getSha256() == null
                        ? null
                        : "https://hyunchang.synology.me:3311/review/"
                                + b.getTarget()
                                + "/"
                                + b.getTaskId()
                                + "/",
                b.getSha256(),
                b.getTestSummary(),
                b.getCheckedAt(),
                history(b),
                available(owner));
    }

    private static ResponseStatusException error(HttpStatus s, String message) {
        return new ResponseStatusException(s, message);
    }
}
