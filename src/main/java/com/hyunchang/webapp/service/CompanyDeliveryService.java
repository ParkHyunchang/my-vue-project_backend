package com.hyunchang.webapp.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyDeliveryDtos.*;
import com.hyunchang.webapp.entity.CompanyDelivery;
import com.hyunchang.webapp.repository.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CompanyDeliveryService {
    private final CompanyTaskRepository tasks;
    private final CompanyDeliveryRepository deliveries;
    private final ObjectMapper mapper;

    public CompanyDeliveryService(
            CompanyTaskRepository tasks,
            CompanyDeliveryRepository deliveries,
            ObjectMapper mapper) {
        this.tasks = tasks;
        this.deliveries = deliveries;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public View view(String owner, Long id) {
        if (tasks.findById(id).filter(t -> Objects.equals(owner, t.getOwnerId())).isEmpty())
            throw error(HttpStatus.NOT_FOUND, "업무를 찾을 수 없습니다.");
        return deliveries
                .findByTaskIdAndOwnerId(id, owner)
                .map(this::view)
                .orElse(
                        new View(
                                "NONE", null, null, null, null, null, null, null, null, List.of()));
    }

    @Transactional
    public View approve(String owner, Long id, Approval input) {
        var task =
                tasks.lockOwned(id, owner)
                        .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "업무를 찾을 수 없습니다."));
        if (input.version() == null || input.version() != task.getVersion())
            throw error(HttpStatus.CONFLICT, "최신 업무를 다시 확인하세요.");
        if (!Boolean.TRUE.equals(input.confirm())
                || !"review-market".equals(input.target())
                || !"APPROVED".equals(task.getStatus()))
            throw error(HttpStatus.BAD_REQUEST, "승인된 리뷰 직거래 기획에 별도 출시 동의가 필요합니다.");
        if (deliveries.existsById(id) || deliveries.existsByOwnerId(owner))
            throw error(HttpStatus.CONFLICT, "이미 출시를 요청한 업무가 있습니다.");
        var d = new CompanyDelivery();
        d.setTaskId(id);
        d.setOwnerId(owner);
        d.setTitle(task.getTitle());
        d.setStatus("QUEUED");
        d.setHistory("[]");
        try {
            var payload = mapper.readTree(task.getPayload());
            var snapshot = mapper.createObjectNode();
            for (String field : List.of("steps", "directions", "revisionBrief"))
                if (payload.has(field)) snapshot.set(field, payload.get(field));
            d.setBrief(
                    task.getBrief()
                            + "\n\n승인된 보고서와 대표 결정:\n"
                            + mapper.writeValueAsString(snapshot));
        } catch (Exception e) {
            throw error(HttpStatus.CONFLICT, "승인 보고서를 읽을 수 없습니다.");
        }
        try {
            if (!mapper.readTree(task.getPayload())
                    .path("revisionBrief")
                    .asText("")
                    .contains("개발자 이력서 첨삭 및 코드 리뷰 직거래"))
                throw error(HttpStatus.BAD_REQUEST, "승인된 리뷰 직거래 선택을 확인할 수 없습니다.");
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw error(HttpStatus.BAD_REQUEST, "확정 방향을 확인할 수 없습니다.");
        }
        append(d, "대표가 개발·출시를 별도 승인했습니다.");
        task.setUpdatedAt(Instant.now());
        tasks.saveAndFlush(task);
        return view(deliveries.saveAndFlush(d));
    }

    @Transactional
    public Claim claim(String owner) {
        var queue = deliveries.lockQueued(owner, PageRequest.of(0, 1));
        if (queue.isEmpty()) return null;
        var d = queue.getFirst();
        d.setStatus("BUILDING");
        d.setLease(UUID.randomUUID().toString());
        append(d, "실행기가 업무를 인수했습니다.");
        deliveries.saveAndFlush(d);
        return new Claim(d.getTaskId(), d.getLease(), d.getTitle());
    }

    @Transactional(readOnly = true)
    public List<Live> live(String owner) {
        return deliveries.findByOwnerIdAndStatus(owner, "LIVE").stream()
                .map(d -> new Live(d.getTaskId(), d.getLease(), d.getSiteUrl(), d.getCommitSha()))
                .toList();
    }

    @Transactional
    public View progress(String owner, Long id, Progress input) {
        var d =
                deliveries
                        .lockOwned(id, owner)
                        .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "실행 업무를 찾을 수 없습니다."));
        if (d.getLease() == null || !Objects.equals(d.getLease(), input.lease()))
            throw error(HttpStatus.CONFLICT, "실행 인수 정보가 일치하지 않습니다.");
        var allowed =
                switch (d.getStatus()) {
                    case "BUILDING" -> Set.of("BUILDING", "TESTING", "FAILED");
                    case "TESTING" -> Set.of("TESTING", "BUILDING", "DEPLOYING", "FAILED");
                    case "DEPLOYING" -> Set.of("DEPLOYING", "LIVE", "FAILED");
                    case "LIVE" -> Set.of("LIVE");
                    default -> Set.<String>of();
                };
        if (input.status() == null || !allowed.contains(input.status()))
            throw error(HttpStatus.CONFLICT, "허용되지 않은 실행 상태 변경입니다.");
        if (input.siteUrl() != null && !validUrl(input.siteUrl()))
            throw error(HttpStatus.BAD_REQUEST, "출시 주소는 유효한 HTTPS 주소여야 합니다.");
        if (input.commitSha() != null && !input.commitSha().matches("[a-fA-F0-9]{7,64}"))
            throw error(HttpStatus.BAD_REQUEST, "커밋 증빙을 확인하세요.");
        if (input.health() != null
                && !Set.of("OK", "ERROR", "ROLLED_BACK").contains(input.health()))
            throw error(HttpStatus.BAD_REQUEST, "운영 상태를 확인하세요.");
        if (input.revenueKrw() != null && input.revenueKrw() < 0)
            throw error(HttpStatus.BAD_REQUEST, "매출은 음수일 수 없습니다.");
        String sha = input.commitSha() != null ? input.commitSha() : d.getCommitSha();
        String url = input.siteUrl() != null ? input.siteUrl() : d.getSiteUrl();
        String tests = input.testSummary() != null ? input.testSummary() : d.getTestSummary();
        if (Set.of("DEPLOYING", "LIVE").contains(input.status())
                && (sha == null || tests == null || tests.isBlank()))
            throw error(HttpStatus.BAD_REQUEST, "배포 전 커밋과 테스트 증빙이 필요합니다.");
        if ("LIVE".equals(input.status()) && (url == null || input.health() == null))
            throw error(HttpStatus.BAD_REQUEST, "운영 주소와 상태 점검이 필요합니다.");
        d.setStatus(input.status());
        d.setCommitSha(sha);
        d.setSiteUrl(url);
        d.setTestSummary(tests);
        if (input.revenueKrw() != null) d.setRevenueKrw(input.revenueKrw());
        if ("LIVE".equals(input.status())) {
            d.setHealth(input.health());
            d.setCheckedAt(Instant.now());
        }
        append(d, input.summary());
        deliveries.saveAndFlush(d);
        return view(d);
    }

    private static boolean validUrl(String value) {
        try {
            var u = URI.create(value);
            return "https".equalsIgnoreCase(u.getScheme())
                    && u.getHost() != null
                    && u.getUserInfo() == null
                    && u.getFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void append(CompanyDelivery d, String summary) {
        var history = new ArrayList<>(history(d));
        var now = Instant.now();
        history.add(new Event(now, d.getStatus(), summary));
        // Bounded operational history; original approval is retained.
        while (history.size() > 200) history.remove(1);
        try {
            d.setHistory(mapper.writeValueAsString(history));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot save delivery history", e);
        }
        d.setUpdatedAt(now);
        d.setSummary(summary);
    }

    private List<Event> history(CompanyDelivery d) {
        try {
            return mapper.readValue(d.getHistory(), new TypeReference<List<Event>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read delivery history", e);
        }
    }

    private View view(CompanyDelivery d) {
        return new View(
                d.getStatus(),
                d.getCommitSha(),
                d.getSiteUrl(),
                d.getSummary(),
                d.getUpdatedAt(),
                d.getCheckedAt(),
                d.getHealth(),
                d.getRevenueKrw(),
                d.getTestSummary(),
                history(d));
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
