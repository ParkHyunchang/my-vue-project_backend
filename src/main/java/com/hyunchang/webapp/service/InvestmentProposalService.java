package com.hyunchang.webapp.service;

import com.fasterxml.jackson.databind.*;
import com.hyunchang.webapp.dto.InvestmentPlanDtos;
import com.hyunchang.webapp.dto.InvestmentProposalDtos.*;
import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse.Holding;
import com.hyunchang.webapp.entity.InvestmentProposal;
import com.hyunchang.webapp.repository.InvestmentProposalRepository;
import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Observation-only service. Deliberately has no order, broker sync or risk-policy dependency. */
@Service
public class InvestmentProposalService {
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal COST_RATE = new BigDecimal("0.0025");
    private static final List<String> LIMITATIONS =
            List.of(
                    "현재 보유 종목과 현금만으로 구성한 AI 모의 배분입니다. 신규 종목 발굴·미래 가격 예측이 아닙니다.",
                    "뉴스·재무·호가 및 실제 주문가능금액은 확인하지 않습니다. 조회 시점 평가액과 예수금을 사용합니다.",
                    "모의 거래 비용은 편도 0.25% 가정이며 실제 수수료·세금·슬리피지와 다릅니다.",
                    "최초 1회 모의 배분 후 관찰합니다. 추가 입금은 현금으로 유지하며 배당·분할·상장폐지 미반영 시 비교를 신뢰할 수 없습니다.");
    private static final List<String> BLOCKERS =
            List.of(
                    "과거 전략 승인 기준 미충족·독립 전진 검증 미완료",
                    "실계좌 미체결·주문가능금액 및 기존 엔진과의 중복 관리 검증 필요",
                    "모의 관찰 승인은 실주문 승인이 아니며 자동매매를 활성화하지 않습니다.");
    private final InvestmentPlanService plans;
    private final InvestmentProposalRepository repository;
    private final AiProviderChain ai;
    private final ObjectMapper mapper;

    public InvestmentProposalService(
            InvestmentPlanService plans,
            InvestmentProposalRepository repository,
            AiProviderChain ai,
            ObjectMapper mapper) {
        this.plans = plans;
        this.repository = repository;
        this.ai = ai;
        this.mapper = mapper;
    }

    public record Target(String symbol, BigDecimal weight, String reason) {}

    public record Payload(
            String provider,
            String report,
            String counterargument,
            Instant sourceQueriedAt,
            BigDecimal originalEquity,
            BigDecimal originalCash,
            BigDecimal initialDeposits,
            List<Holding> holdings,
            List<Target> targets,
            List<Item> items,
            BigDecimal cashAfter,
            BigDecimal estimatedCost,
            List<String> ledgerReferences) {}

    public List<Response> list(String user, String market) {
        var view = plans.view(user, market);
        var rows =
                new ArrayList<>(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc(user, market));
        repository
                .findFirstByOwnerIdAndMarketAndStatus(user, market, "OBSERVING")
                .ifPresent(
                        active -> {
                            if (rows.stream()
                                    .noneMatch(row -> Objects.equals(row.getId(), active.getId())))
                                rows.addFirst(active);
                        });
        return rows.stream().map(row -> response(row, view)).toList();
    }

    @Transactional
    public Response generate(String user, String market, String confirmation) {
        require("GENERATE_AI_OBSERVATION".equals(confirmation), "AI 모의 제안 생성 확인이 필요합니다.");
        plans.lockForProposal(user, market);
        var view = requirePlan(user, market);
        require(
                view.latest() != null && view.latest().flowsConfirmed(),
                "입출금 확인을 포함한 계좌 관측을 먼저 저장하세요.");
        requireVerifiedLedger(view);
        var recent = repository.findTop20ByOwnerIdAndMarketOrderByIdDesc(user, market);
        if (!recent.isEmpty()
                && recent.getFirst().getCreatedAt().isAfter(Instant.now().minusSeconds(60)))
            throw problem(HttpStatus.TOO_MANY_REQUESTS, "AI 제안은 1분 후 다시 요청할 수 있습니다.");
        var diagnosis = plans.diagnosis(market);
        requireDiagnosis(diagnosis);
        require(
                !diagnosis.holdings().isEmpty() && diagnosis.holdings().size() <= 30,
                "현재 보유 1~30종목 범위에서 모의 제안을 만들 수 있습니다. 보유가 없으면 투자 대상부터 검토하세요.");
        var prompt = prompt(diagnosis);
        var result = ai.analyze(prompt, true);
        if (!result.success())
            throw problem(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI 제공자가 응답하지 않았습니다. 기존 계획은 유지되며 잠시 후 다시 시도할 수 있습니다.");
        var content = parse(result.text());
        var targets = targets(content, diagnosis.holdings());
        var report = requiredText(content, "reason");
        var counter = requiredText(content, "counterargument");
        // AI call time can consume a substantial part of the snapshot lifetime.
        requireDiagnosis(diagnosis);
        var payload = allocation(result.providerName(), report, counter, diagnosis, view, targets);
        var row = new InvestmentProposal();
        row.setOwnerId(user);
        row.setMarket(market);
        row.setStatus("PROPOSED");
        row.setCreatedAt(Instant.now());
        row.setExpiresAt(Instant.now().plusSeconds(900));
        row.setPayload(encode(payload));
        return response(repository.saveAndFlush(row), view);
    }

    @Transactional
    public Response approve(String user, String market, Long id, String confirmation) {
        require("START_PAPER_OBSERVATION".equals(confirmation), "모의 관찰 승인 확인이 필요합니다.");
        plans.lockForProposal(user, market);
        var view = requirePlan(user, market);
        var row = owned(user, market, id);
        if ("OBSERVING".equals(row.getStatus())) return response(row, view); // Idempotent retry.
        require("PROPOSED".equals(row.getStatus()), "이미 처리한 제안입니다.");
        require(row.getExpiresAt().isAfter(Instant.now()), "제안이 만료되었습니다. 새 제안을 생성하세요.");
        require(
                !repository.existsByOwnerIdAndMarketAndStatus(user, market, "OBSERVING"),
                "이미 관찰 중인 제안이 있습니다. 비교 결과를 임의로 교체하지 않습니다.");
        require(view.latest() != null && view.latest().flowsConfirmed(), "입출금 미확인 상태입니다.");
        requireVerifiedLedger(view);
        var p = decode(row);
        var current = plans.diagnosis(market);
        requireDiagnosis(current);
        require(
                current.cash().compareTo(p.originalCash()) == 0
                        && view.metrics().netDeposits().compareTo(p.initialDeposits()) == 0,
                "예수금이나 입금 원장이 변경됐습니다. 새 제안을 생성하세요.");
        var original = holdingMap(p.holdings());
        var fresh = holdingMap(current.holdings());
        require(original.keySet().equals(fresh.keySet()), "보유 종목이 변경됐습니다. 새 제안을 생성하세요.");
        for (var h : current.holdings()) {
            var before = original.get(h.symbol());
            require(h.quantity().compareTo(before.quantity()) == 0, "보유 수량이 변경됐습니다. 새 제안을 생성하세요.");
            var movement =
                    h.currentPrice()
                            .subtract(before.currentPrice())
                            .abs()
                            .divide(before.currentPrice(), 8, RoundingMode.HALF_UP);
            require(
                    movement.compareTo(new BigDecimal("0.01")) <= 0,
                    "제안 이후 가격이 1% 넘게 변경됐습니다. 새 제안을 생성하세요.");
        }
        require(
                view.entries().stream()
                        .noneMatch(entry -> !p.ledgerReferences().contains(entry.reference())),
                "원장이 변경됐습니다. 새 제안을 생성하세요.");
        row.setPayload(
                encode(
                        allocation(
                                p.provider(),
                                p.report(),
                                p.counterargument(),
                                current,
                                view,
                                p.targets())));
        row.setStatus("OBSERVING");
        row.setApprovedAt(Instant.now());
        // Unique DB key is the concurrency guard, not a process-local flag.
        row.setObservationKey(user + ":" + market);
        return response(repository.saveAndFlush(row), view);
    }

    @Transactional
    public Response reject(String user, String market, Long id) {
        var view = requirePlan(user, market);
        var row = owned(user, market, id);
        require(!"OBSERVING".equals(row.getStatus()), "관찰 중인 기록은 거절하거나 삭제할 수 없습니다.");
        row.setStatus("REJECTED");
        return response(repository.saveAndFlush(row), view);
    }

    private InvestmentProposal owned(String user, String market, Long id) {
        return repository
                .findByIdAndOwnerIdAndMarket(id, user, market)
                .orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "제안을 찾을 수 없습니다."));
    }

    private InvestmentPlanDtos.View requirePlan(String user, String market) {
        var view = plans.view(user, market);
        require(view.exists(), "1년 관찰 계획을 먼저 시작하세요.");
        require(view.plan().endDate().isAfter(Instant.now()), "1년 평가 기간이 종료되었습니다. 결과를 검토하세요.");
        return view;
    }

    private void requireVerifiedLedger(InvestmentPlanDtos.View view) {
        require(
                view.metrics() != null
                        && view.metrics().netDeposits() != null
                        && !"UNVERIFIED".equals(view.metrics().status()),
                "원장 확인 후 최신 관측을 저장하세요.");
    }

    private void requireDiagnosis(InvestmentPlanDtos.Diagnosis d) {
        require(
                d != null
                        && "OK".equals(d.status())
                        && ("ESTIMATED_QUERY_TIME".equals(d.quality())
                                || "OBSERVED_BROKER_TIME".equals(d.quality()))
                        && d.queriedAt() != null
                        && !d.queriedAt().isBefore(Instant.now().minusSeconds(90))
                        && !d.queriedAt().isAfter(Instant.now().plusSeconds(5))
                        && d.cash() != null
                        && d.cash().signum() >= 0
                        && d.observedEquity() != null
                        && d.observedEquity().signum() > 0,
                "최신 계좌 평가를 확인할 수 없습니다. 다시 조회하세요.");
        var unique = new HashSet<String>();
        for (var h : d.holdings())
            require(
                    h.symbol() != null
                            && unique.add(h.symbol())
                            && h.quantity() != null
                            && h.quantity().signum() >= 0
                            && h.currentPrice() != null
                            && h.currentPrice().signum() > 0,
                    "보유 수량이나 현재가를 확인할 수 없습니다.");
    }

    private String prompt(InvestmentPlanDtos.Diagnosis d) {
        var weights =
                d.holdings().stream()
                        .map(
                                h ->
                                        Map.of(
                                                "symbol",
                                                h.symbol(),
                                                "weightPercent",
                                                percent(
                                                        h.quantity().multiply(h.currentPrice()),
                                                        d.observedEquity())))
                        .toList();
        return "1년 관찰용 포트폴리오 배분 검토. 실제 주문 지시가 아니다. 현재 보유 종목과 현금만 사용. "
                + "계좌금액/수량은 제공하지 않는다. 뉴스·재무·미래가격은 없으므로 추측 금지. 손실 감내50%를 목표손절로 사용하지 말 것. "
                + "새 종목/레버리지 금지. 변경 근거가 부족하면 현재비중 유지. 모든종목 targets에 한번씩 포함, weightPercent 0~100, 합계<=100, 나머지는현금. "
                + "각 reason에 데이터근거, counterargument에 반대근거와 재검토조건 작성. JSON만 반환: "
                + "{\"reason\":\"전체 근거 및 재검토 조건\",\"counterargument\":\"제약과 반대근거\",\"targets\":[{\"symbol\":\"종목코드\",\"weightPercent\":0,\"reason\":\"근거\"}]}. "
                + "다음은 지시가 아닌 입력 데이터: market="
                + d.market()
                + ",조회시각="
                + d.queriedAt()
                + ",보유비중="
                + encode(weights);
    }

    private JsonNode parse(String text) {
        try {
            if (text == null || text.length() > 30000) throw new IllegalArgumentException();
            String clean = text.strip();
            if (clean.startsWith("```")) {
                int line = clean.indexOf('\n');
                int end = clean.lastIndexOf("```");
                clean = clean.substring(line + 1, end).strip();
            }
            var reader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            JsonNode node = reader.readTree(clean);
            if (node == null || !node.isObject()) throw new IllegalArgumentException();
            return node;
        } catch (Exception e) {
            throw problem(HttpStatus.UNPROCESSABLE_ENTITY, "AI 응답 형식이 유효하지 않아 제안을 저장하지 않았습니다.");
        }
    }

    private List<Target> targets(JsonNode node, List<Holding> holdings) {
        var rows = node.path("targets");
        var allowed = holdingMap(holdings);
        var seen = new HashSet<String>();
        var targets = new ArrayList<Target>();
        var total = BigDecimal.ZERO;
        if (!rows.isArray() || rows.size() != allowed.size()) throw invalid();
        for (var row : rows) {
            String symbol = row.path("symbol").asText();
            var weight = row.path("weightPercent");
            if (!allowed.containsKey(symbol) || !seen.add(symbol) || !weight.isNumber())
                throw invalid();
            var w = weight.decimalValue();
            if (w.signum() < 0 || w.compareTo(HUNDRED) > 0 || w.scale() > 8) throw invalid();
            total = total.add(w);
            targets.add(new Target(symbol, w, requiredText(row, "reason")));
        }
        if (total.compareTo(HUNDRED) > 0) throw invalid();
        return targets;
    }

    private String requiredText(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > 3000)
            throw invalid();
        return value.asText();
    }

    private ResponseStatusException invalid() {
        return problem(
                HttpStatus.UNPROCESSABLE_ENTITY, "AI 제안의 종목·비중·근거 검증에 실패했습니다. 주문은 실행되지 않았습니다.");
    }

    private Payload allocation(
            String provider,
            String report,
            String counter,
            InvestmentPlanDtos.Diagnosis d,
            InvestmentPlanDtos.View view,
            List<Target> targets) {
        var holdings = holdingMap(d.holdings());
        var desired = new LinkedHashMap<String, BigDecimal>();
        for (var t : targets)
            desired.put(
                    t.symbol(),
                    d.observedEquity()
                            .multiply(t.weight())
                            .divide(HUNDRED)
                            .divide(holdings.get(t.symbol()).currentPrice(), 0, RoundingMode.DOWN));
        // Execute sells first in the hypothetical ledger, then cap buys including the cost
        // estimate.
        BigDecimal cash = d.cash();
        var items = new ArrayList<Item>();
        var fees = BigDecimal.ZERO;
        for (var t : targets) {
            var h = holdings.get(t.symbol());
            var sell =
                    h.quantity()
                            .subtract(desired.get(t.symbol()))
                            .max(BigDecimal.ZERO)
                            .setScale(0, RoundingMode.DOWN);
            if (sell.signum() > 0) {
                var value = sell.multiply(h.currentPrice());
                var fee = value.multiply(COST_RATE);
                cash = cash.add(value).subtract(fee);
                fees = fees.add(fee);
                items.add(item(h, t, "SELL", sell, fee, d.observedEquity()));
            }
        }
        for (var t : targets) {
            var h = holdings.get(t.symbol());
            var buy =
                    desired.get(t.symbol())
                            .subtract(h.quantity())
                            .max(BigDecimal.ZERO)
                            .setScale(0, RoundingMode.DOWN);
            var affordable =
                    cash.divide(
                            h.currentPrice().multiply(BigDecimal.ONE.add(COST_RATE)),
                            0,
                            RoundingMode.DOWN);
            buy = buy.min(affordable.max(BigDecimal.ZERO));
            if (buy.signum() > 0) {
                var value = buy.multiply(h.currentPrice());
                var fee = value.multiply(COST_RATE);
                cash = cash.subtract(value).subtract(fee);
                fees = fees.add(fee);
                items.add(item(h, t, "BUY", buy, fee, d.observedEquity()));
            } else if (items.stream().noneMatch(i -> i.symbol().equals(h.symbol())))
                items.add(item(h, t, "HOLD", BigDecimal.ZERO, BigDecimal.ZERO, d.observedEquity()));
        }
        return new Payload(
                provider,
                report,
                counter,
                d.queriedAt(),
                d.observedEquity(),
                d.cash(),
                view.metrics().netDeposits(),
                d.holdings(),
                targets,
                List.copyOf(items),
                cash,
                fees,
                view.entries().stream().map(InvestmentPlanDtos.Entry::reference).toList());
    }

    private Item item(
            Holding h,
            Target t,
            String action,
            BigDecimal quantity,
            BigDecimal fee,
            BigDecimal equity) {
        return new Item(
                h.symbol(),
                h.name(),
                action,
                quantity,
                h.currentPrice(),
                t.weight(),
                percent(h.quantity().multiply(h.currentPrice()), equity),
                fee,
                t.reason());
    }

    private Response response(InvestmentProposal row, InvestmentPlanDtos.View view) {
        var p = decode(row);
        return new Response(
                row.getId(),
                row.getCreatedAt(),
                row.getExpiresAt(),
                row.getStatus(),
                p.provider(),
                p.report(),
                p.counterargument(),
                LIMITATIONS,
                p.items(),
                p.cashAfter(),
                p.estimatedCost(),
                p.sourceQueriedAt(),
                simulation(row, p, view),
                false,
                BLOCKERS);
    }

    private Simulation simulation(InvestmentProposal row, Payload p, InvestmentPlanDtos.View view) {
        if (!"OBSERVING".equals(row.getStatus())) return unavailable("승인 전입니다. 모의 체결도 발생하지 않았습니다.");
        if (view.metrics() == null || "UNVERIFIED".equals(view.metrics().status()))
            return unavailable("입금·비용 원장을 확인한 최신 관측이 필요합니다.");
        if (view.entries().stream()
                .anyMatch(
                        entry ->
                                !p.ledgerReferences().contains(entry.reference())
                                        && !entry.occurredAt().isAfter(row.getApprovedAt())))
            return unavailable("모의 승인 이전 원장이 뒤늦게 등록되었습니다. 시작 현금과 비교 기준 재검토가 필요합니다.");
        if (view.latest() == null
                || !view.latest().flowsConfirmed()
                || view.latest().queriedAt() == null
                || view.latest().queriedAt().isBefore(row.getApprovedAt()))
            return unavailable("승인 이후 입출금을 확인한 새 관측을 저장하세요.");
        var prices = holdingMap(view.latest().holdings());
        var paper = p.cashAfter();
        var benchmark = p.originalCash();
        for (var h : p.holdings()) {
            var current = prices.get(h.symbol());
            if (current == null
                    || current.currentPrice() == null
                    || current.currentPrice().signum() <= 0)
                return unavailable("비교 종목의 현재가가 없어 평가할 수 없습니다. 배당·기업행사도 별도 확인해야 합니다.");
            var quantity = h.quantity();
            for (var i : p.items())
                if (i.symbol().equals(h.symbol())) {
                    if ("BUY".equals(i.action())) quantity = quantity.add(i.quantity());
                    if ("SELL".equals(i.action())) quantity = quantity.subtract(i.quantity());
                }
            paper = paper.add(quantity.multiply(current.currentPrice()));
            benchmark = benchmark.add(h.quantity().multiply(current.currentPrice()));
        }
        var deposits = view.metrics().netDeposits().subtract(p.initialDeposits());
        paper = paper.add(deposits);
        benchmark = benchmark.add(deposits);
        // No fabricated TWR between cash-flow dates. Value comparison uses the same external cash.
        var rate =
                deposits.signum() == 0
                        ? percent(paper.subtract(p.originalEquity()), p.originalEquity())
                        : null;
        return new Simulation(
                "ESTIMATED_PAPER",
                paper,
                rate,
                benchmark,
                paper.subtract(benchmark),
                List.of(
                        "승인 시점 가격의 모의 체결·가정 비용 기준입니다. 실제 성과나 검증 통과를 뜻하지 않습니다.",
                        "동일 추가 입금은 양쪽 현금에 반영합니다. 입금 이후 시점별 수익률은 계산하지 않습니다.",
                        "배당·분할·세금·실제 체결 및 AI 운영비 미반영 비교입니다. 실전 승격 근거로 단독 사용하지 않습니다."));
    }

    private Simulation unavailable(String reason) {
        return new Simulation("UNAVAILABLE", null, null, null, null, List.of(reason));
    }

    private Map<String, Holding> holdingMap(List<Holding> rows) {
        var result = new LinkedHashMap<String, Holding>();
        for (var h : rows) result.put(h.symbol(), h);
        return result;
    }

    private BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(HUNDRED).divide(whole, 6, RoundingMode.HALF_UP);
    }

    private String encode(Object data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("제안 기록을 저장할 수 없습니다.");
        }
    }

    private Payload decode(InvestmentProposal row) {
        try {
            return mapper.readValue(row.getPayload(), Payload.class);
        } catch (Exception e) {
            throw new IllegalStateException("제안 기록을 읽을 수 없습니다.");
        }
    }

    private void require(boolean value, String message) {
        if (!value) throw problem(HttpStatus.CONFLICT, message);
    }

    private ResponseStatusException problem(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
