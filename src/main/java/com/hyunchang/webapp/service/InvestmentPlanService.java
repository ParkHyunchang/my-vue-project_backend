package com.hyunchang.webapp.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.InvestmentPlanDtos.*;
import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse.Holding;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import com.hyunchang.webapp.service.kiwoom.KiwoomAutoTradeState;
import com.hyunchang.webapp.service.kiwoom.KiwoomUsAutoTradeState;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Observation ledger only. Engine state is read only; no execution or risk-state writes. */
@Service
@Transactional
public class InvestmentPlanService {
    private final InvestmentPlanRepository plans;
    private final InvestmentPlanSnapshotRepository snapshots;
    private final InvestmentPlanEntryRepository entries;
    private final KiwoomAccountOverviewService overview;
    private final ObjectMapper mapper;
    private final KiwoomAutoTradeState krState;
    private final KiwoomUsAutoTradeState usState;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final MathContext MC = MathContext.DECIMAL128;

    public InvestmentPlanService(
            InvestmentPlanRepository plans,
            InvestmentPlanSnapshotRepository snapshots,
            InvestmentPlanEntryRepository entries,
            KiwoomAccountOverviewService overview,
            ObjectMapper mapper,
            KiwoomAutoTradeState krState,
            KiwoomUsAutoTradeState usState) {
        this.plans = plans;
        this.snapshots = snapshots;
        this.entries = entries;
        this.overview = overview;
        this.mapper = mapper;
        this.krState = krState;
        this.usState = usState;
    }

    @Transactional(readOnly = true)
    public Diagnosis diagnosis(String market) {
        market(market);
        var result =
                overview.overview().markets().stream()
                        .filter(m -> market.equals(m.market()))
                        .findFirst()
                        .orElseThrow(() -> failure("시장 계좌 응답이 없습니다."));
        var issues = new ArrayList<String>();
        if (!"OK".equals(result.status())) issues.add("BROKER_QUERY_UNAVAILABLE");
        if (!recent(result.queriedAt())) issues.add("QUERY_STALE_OR_UNKNOWN");
        if (result.dataAsOf() == null) issues.add("BROKER_TIME_UNKNOWN_QUERY_TIME_ESTIMATE");
        else if (!recent(result.dataAsOf())) issues.add("BROKER_DATA_STALE");
        boolean complete =
                result.cash() != null && result.cash().signum() >= 0 && result.holdings() != null;
        BigDecimal equity = result.cash();
        Set<String> symbols = new HashSet<>();
        if (result.holdings() != null)
            for (var holding : result.holdings()) {
                if (holding.symbol() == null
                        || !symbols.add(holding.symbol())
                        || holding.quantity() == null
                        || holding.quantity().signum() < 0
                        || holding.currentPrice() == null
                        || holding.currentPrice().signum() <= 0
                        || !currency(market).equals(holding.currency())) complete = false;
                else if (equity != null)
                    equity = equity.add(holding.quantity().multiply(holding.currentPrice()));
            }
        if (!complete) {
            issues.add("VALUATION_INCOMPLETE");
            equity = null;
        }
        if (!currency(market).equals(result.currency())) {
            issues.add("CURRENCY_MISMATCH");
            equity = null;
        }
        boolean available =
                "OK".equals(result.status())
                        && recent(result.queriedAt())
                        && (result.dataAsOf() == null || recent(result.dataAsOf()))
                        && complete
                        && equity != null;
        return new Diagnosis(
                market,
                currency(market),
                result.status(),
                result.queriedAt(),
                result.dataAsOf(),
                equity,
                result.cash(),
                result.holdings() == null ? List.of() : result.holdings(),
                !available
                        ? "UNAVAILABLE"
                        : result.dataAsOf() == null
                                ? "ESTIMATED_QUERY_TIME"
                                : "OBSERVED_BROKER_TIME",
                List.copyOf(issues),
                engineState(market),
                false,
                null,
                "UNKNOWN");
    }

    public synchronized View start(String userId, String market, StartRequest request) {
        identity(userId);
        market(market);
        if (request == null || !"START_OBSERVATION_PLAN".equals(request.confirmation()))
            throw bad("시작 기준 확인이 필요합니다.");
        if (plans.findByOwnerIdAndMarket(userId, market).isPresent())
            throw failure("시작 기준은 이미 저장되어 변경할 수 없습니다.");
        var diagnosis = usable(diagnosis(market));
        if (diagnosis.observedEquity().signum() <= 0) throw failure("양수 시작 평가액이 필요합니다.");
        var plan = new InvestmentPlan();
        plan.setOwnerId(userId);
        plan.setMarket(market);
        plan.setCurrency(currency(market));
        plan.setStartedAt(micros(diagnosis.queriedAt()));
        plan.setEndsAt(diagnosis.queriedAt().atZone(KST).plusYears(1).toInstant());
        plans.saveAndFlush(plan);
        saveSnapshot(plan, diagnosis, true);
        return view(userId, market);
    }

    public View observe(String userId, String market, ObservationRequest request) {
        var plan = owned(userId, market, true);
        if (Instant.now().isAfter(plan.getEndsAt())) throw failure("계획의 1년 관측 기간이 종료되었습니다.");
        var diagnosis = usable(diagnosis(market));
        var existing = snapshots.findByPlanIdOrderByQueriedAtAscIdAsc(plan.getId());
        if (!existing.isEmpty()
                && !micros(diagnosis.queriedAt()).isAfter(existing.getLast().getQueriedAt()))
            throw failure("동일 조회 캐시입니다. 30초 이후 새 관측을 저장하세요.");
        saveSnapshot(plan, diagnosis, request != null && request.flowsConfirmed());
        return view(userId, market);
    }

    public View addEntry(String userId, String market, EntryRequest request) {
        var plan = owned(userId, market, true);
        validateEntry(plan, request);
        var found = entries.findByPlanIdAndReference(plan.getId(), request.reference().trim());
        if (found.isPresent()) {
            var e = found.get();
            if (!e.getType().equals(request.type())
                    || e.getAmount().compareTo(request.amount()) != 0
                    || !e.getOccurredAt().equals(micros(request.occurredAt()))
                    || e.getBeforeEquity().compareTo(request.beforeEquity()) != 0
                    || e.getAfterEquity().compareTo(request.afterEquity()) != 0
                    || !e.getEvidenceNote().equals(request.evidenceNote().trim()))
                throw failure("동일 참조번호의 기존 기록을 변경할 수 없습니다.");
            return view(userId, market);
        }
        if (entries.findByPlanIdOrderByOccurredAtAscIdAsc(plan.getId()).stream()
                .anyMatch(e -> e.getOccurredAt().equals(micros(request.occurredAt()))))
            throw failure("같은 발생시각의 다른 원장이 있습니다. 거래 순서를 확인할 수 있는 실제 발생시각을 입력하세요.");
        var e = new InvestmentPlanEntry();
        e.setPlan(plan);
        e.setReference(request.reference().trim());
        e.setType(request.type());
        e.setAmount(request.amount());
        e.setOccurredAt(micros(request.occurredAt()));
        e.setBeforeEquity(request.beforeEquity());
        e.setAfterEquity(request.afterEquity());
        e.setEvidenceNote(request.evidenceNote().trim());
        e.setRecordedAt(Instant.now());
        entries.saveAndFlush(e);
        return view(userId, market);
    }

    @Transactional(readOnly = true)
    public View view(String userId, String market) {
        identity(userId);
        market(market);
        var readiness =
                new Readiness(
                        false,
                        engineState(market),
                        List.of(
                                "OBSERVATION_ONLY_NO_EXECUTION_APPROVAL",
                                "EXISTING_ENGINE_AND_PENDING_ORDER_CONFLICT_REQUIRES_REVIEW",
                                "NEW_LEDGER_DOES_NOT_UPDATE_EXISTING_10_PERCENT_RISK_LEDGER",
                                "CASH_IS_DEPOSIT_NOT_ORDERABLE_CASH",
                                "RETURN_EVIDENCE_DOES_NOT_AUTHORIZE_AUTOMATION"));
        var maybe = plans.findByOwnerIdAndMarket(userId, market);
        if (maybe.isEmpty())
            return new View(false, null, null, null, List.of(), List.of(), readiness);
        var p = maybe.get();
        var ss = snapshots.findByPlanIdOrderByQueriedAtAscIdAsc(p.getId());
        var es = entries.findByPlanIdOrderByOccurredAtAscIdAsc(p.getId());
        if (ss.isEmpty()) throw failure("시작 스냅샷을 확인할 수 없습니다.");
        var first = ss.getFirst();
        var last = ss.getLast();
        var issues = new ArrayList<String>();
        if (!last.isFlowsConfirmed()) issues.add("CAPITAL_FLOW_COMPLETENESS_UNCONFIRMED");
        if (es.stream().anyMatch(e -> e.getOccurredAt().isAfter(last.getQueriedAt())))
            issues.add("OBSERVATION_REQUIRED_AFTER_LEDGER_ENTRY");
        var valuedEntries =
                es.stream().filter(e -> !e.getOccurredAt().isAfter(last.getQueriedAt())).toList();
        var metrics = calculate(ss, valuedEntries, issues);
        return new View(
                true,
                new Plan(
                        p.getId(),
                        market,
                        p.getCurrency(),
                        p.getStartedAt(),
                        p.getEndsAt(),
                        first.getEquity(),
                        holdings(first),
                        "OBSERVATION_ONLY"),
                snapshot(last),
                metrics,
                monthly(ss, es),
                es.stream().map(this::entry).toList(),
                readiness);
    }

    private Metrics calculate(
            List<InvestmentPlanSnapshot> ss, List<InvestmentPlanEntry> es, List<String> blockers) {
        var first = ss.getFirst();
        var last = ss.getLast();
        BigDecimal deposits = sum(es, "DEPOSIT"),
                externalCosts = sum(es, "EXTERNAL_COST"),
                costs = sum(es, "COST").add(externalCosts);
        var issues = new ArrayList<>(blockers);
        if (!recent(last.getQueriedAt())) issues.add("HISTORICAL_OBSERVATION_NOT_CURRENT_VALUE");
        issues.add("ACCOUNT_NAV_RETURN_AND_DRAWDOWN_EXCLUDE_EXTERNAL_COSTS_PNL_INCLUDES_THEM");
        issues.add("USER_CONFIRMED_FLOW_EVIDENCE_NOT_BROKER_VERIFIED");
        issues.add("OBSERVED_DRAWDOWN_ONLY_INTRADAY_AND_GAP_LOSSES_MAY_BE_MISSED");
        if (ss.stream().anyMatch(s -> s.getDataAsOf() == null))
            issues.add("BROKER_TIME_UNKNOWN_QUERY_TIME_ESTIMATE");
        if (!blockers.isEmpty())
            return new Metrics(deposits, costs, null, null, null, null, null, "UNVERIFIED", issues);
        // Deposits issue units at the explicitly evidenced pre-deposit NAV. Costs remain in equity.
        BigDecimal units = first.getEquity(), peak = BigDecimal.ONE, maxDrawdown = BigDecimal.ZERO;
        int next = 0;
        for (var s : ss) {
            while (next < es.size() && !es.get(next).getOccurredAt().isAfter(s.getQueriedAt())) {
                var e = es.get(next++);
                if ("EXTERNAL_COST".equals(e.getType())) continue;
                var beforeNav = e.getBeforeEquity().divide(units, MC);
                if (beforeNav.signum() <= 0)
                    return new Metrics(
                            deposits,
                            costs,
                            null,
                            null,
                            null,
                            null,
                            null,
                            "UNVERIFIED",
                            List.of("NONPOSITIVE_PRE_FLOW_NAV"));
                peak = peak.max(beforeNav);
                maxDrawdown = maxDrawdown.max(drawdown(beforeNav, peak));
                if ("DEPOSIT".equals(e.getType()))
                    units = units.add(e.getAmount().divide(beforeNav, MC));
                var afterNav = e.getAfterEquity().divide(units, MC);
                peak = peak.max(afterNav);
                maxDrawdown = maxDrawdown.max(drawdown(afterNav, peak));
            }
            // Unconfirmed intermediate observations are not evidence of a valid NAV high.
            if (s.isFlowsConfirmed()) {
                var nav = s.getEquity().divide(units, MC);
                peak = peak.max(nav);
                maxDrawdown = maxDrawdown.max(drawdown(nav, peak));
            }
        }
        var nav = last.getEquity().divide(units, MC);
        BigDecimal benchmark = benchmark(first, last, deposits);
        issues.add("BENCHMARK_PRICE_ONLY_EXCLUDES_DIVIDENDS_TAX_AND_FEES");
        if (benchmark == null) issues.add("BASELINE_HOLDING_QUOTES_MISSING");
        return new Metrics(
                deposits,
                costs,
                last.getEquity()
                        .subtract(first.getEquity())
                        .subtract(deposits)
                        .subtract(externalCosts),
                percent(nav.subtract(BigDecimal.ONE)),
                maxDrawdown,
                benchmark,
                benchmark != null && deposits.signum() == 0
                        ? percent(benchmark.divide(first.getEquity(), MC).subtract(BigDecimal.ONE))
                        : null,
                "ESTIMATED_QUERY_TIME",
                List.copyOf(issues));
    }

    private BigDecimal benchmark(
            InvestmentPlanSnapshot first, InvestmentPlanSnapshot last, BigDecimal deposits) {
        var prices = new HashMap<String, BigDecimal>();
        for (var h : holdings(last)) prices.put(h.symbol(), h.currentPrice());
        var value = first.getCash().add(deposits);
        for (var h : holdings(first)) {
            var price = prices.get(h.symbol());
            if (price == null) return null;
            value = value.add(h.quantity().multiply(price));
        }
        return value;
    }

    private List<Monthly> monthly(List<InvestmentPlanSnapshot> ss, List<InvestmentPlanEntry> es) {
        var groups = new TreeMap<String, List<InvestmentPlanSnapshot>>();
        for (var s : ss)
            groups.computeIfAbsent(
                            YearMonth.from(s.getQueriedAt().atZone(KST)).toString(),
                            k -> new ArrayList<>())
                    .add(s);
        var result = new ArrayList<Monthly>();
        for (var group : groups.entrySet()) {
            var points = group.getValue();
            var first = points.getFirst();
            var last = points.getLast();
            var flows =
                    es.stream()
                            .filter(
                                    e ->
                                            e.getOccurredAt().isAfter(first.getQueriedAt())
                                                    && !e.getOccurredAt()
                                                            .isAfter(last.getQueriedAt()))
                            .toList();
            boolean valid =
                    points.size() > 1
                            && first.getEquity().signum() > 0
                            && first.isFlowsConfirmed()
                            && last.isFlowsConfirmed();
            var m = valid ? calculate(points, flows, List.of()) : null;
            result.add(
                    new Monthly(
                            group.getKey(),
                            first.getQueriedAt(),
                            last.getQueriedAt(),
                            sum(flows, "DEPOSIT"),
                            sum(flows, "COST").add(sum(flows, "EXTERNAL_COST")),
                            m == null ? null : m.investmentPnl(),
                            m == null ? null : m.returnPercent(),
                            valid
                                    ? "OBSERVED_INTERVAL_NOT_FULL_CALENDAR_MONTH"
                                    : "INSUFFICIENT_OBSERVATIONS"));
        }
        return result;
    }

    private void validateEntry(InvestmentPlan p, EntryRequest r) {
        if (r == null
                || r.reference() == null
                || r.reference().isBlank()
                || r.reference().length() > 100
                || !List.of("DEPOSIT", "COST", "EXTERNAL_COST")
                        .contains(r.type() == null ? "" : r.type())
                || !validAmount(r.amount(), true)
                || !validAmount(r.beforeEquity(), false)
                || !validAmount(r.afterEquity(), false)
                || r.evidenceNote() == null
                || r.evidenceNote().isBlank()
                || r.evidenceNote().length() > 1000
                || r.occurredAt() == null
                || !r.occurredAt().isAfter(p.getStartedAt())
                || r.occurredAt().isAfter(Instant.now())
                || r.occurredAt().isAfter(p.getEndsAt()))
            throw bad("입금·비용 금액, 실제 발생시각과 전후 평가액 근거를 확인하세요.");
        var expected =
                "DEPOSIT".equals(r.type())
                        ? r.beforeEquity().add(r.amount())
                        : "COST".equals(r.type())
                                ? r.beforeEquity().subtract(r.amount())
                                : r.beforeEquity();
        if (expected.compareTo(r.afterEquity()) != 0
                || ("DEPOSIT".equals(r.type()) && r.beforeEquity().signum() == 0))
            throw bad("외부입금은 이전 평가액+금액, 계좌 차감 비용은 이전 평가액−금액, 외부 운영비는 이전·이후 계좌 평가액이 같아야 합니다.");
    }

    private boolean validAmount(BigDecimal v, boolean positive) {
        return v != null
                && v.scale() <= 8
                && v.precision() - v.scale() <= 16
                && (positive ? v.signum() > 0 : v.signum() >= 0);
    }

    /** Acquire before any proposal reads; the caller holds this lock through its transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockForProposal(String userId, String market) {
        owned(userId, market, true);
    }

    private InvestmentPlan owned(String userId, String market, boolean lock) {
        identity(userId);
        market(market);
        return (lock
                        ? plans.lockOwned(userId, market)
                        : plans.findByOwnerIdAndMarket(userId, market))
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "본인의 운용 계획이 없습니다."));
    }

    private Diagnosis usable(Diagnosis d) {
        if ("UNAVAILABLE".equals(d.quality()) || d.observedEquity() == null)
            throw failure("최신 잔고·현금·가격을 확인해야 관측 기준을 저장할 수 있습니다.");
        return d;
    }

    private void saveSnapshot(InvestmentPlan p, Diagnosis d, boolean confirmed) {
        try {
            var s = new InvestmentPlanSnapshot();
            s.setPlan(p);
            s.setCapturedAt(Instant.now());
            s.setQueriedAt(micros(d.queriedAt()));
            s.setDataAsOf(d.dataAsOf());
            s.setEquity(d.observedEquity());
            s.setCash(d.cash());
            s.setHoldingsJson(mapper.writeValueAsString(d.holdings()));
            s.setFlowsConfirmed(confirmed);
            s.setQuality(d.quality());
            snapshots.saveAndFlush(s);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw failure("보유 기록을 저장할 수 없습니다.");
        }
    }

    private List<Holding> holdings(InvestmentPlanSnapshot s) {
        try {
            return mapper.readValue(s.getHoldingsJson(), new TypeReference<List<Holding>>() {});
        } catch (Exception e) {
            throw failure("보유 스냅샷을 확인할 수 없습니다.");
        }
    }

    private Snapshot snapshot(InvestmentPlanSnapshot s) {
        return new Snapshot(
                s.getId(),
                s.getCapturedAt(),
                s.getQueriedAt(),
                s.getDataAsOf(),
                s.getEquity(),
                s.getCash(),
                holdings(s),
                s.isFlowsConfirmed(),
                s.getQuality());
    }

    private Entry entry(InvestmentPlanEntry e) {
        return new Entry(
                e.getId(),
                e.getReference(),
                e.getType(),
                e.getAmount(),
                e.getOccurredAt(),
                e.getBeforeEquity(),
                e.getAfterEquity(),
                e.getEvidenceNote(),
                e.getRecordedAt());
    }

    private BigDecimal sum(List<InvestmentPlanEntry> es, String type) {
        return es.stream()
                .filter(e -> type.equals(e.getType()))
                .map(InvestmentPlanEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal percent(BigDecimal v) {
        return v.multiply(BigDecimal.valueOf(100)).setScale(6, RoundingMode.HALF_UP);
    }

    private BigDecimal drawdown(BigDecimal nav, BigDecimal peak) {
        return peak.signum() > 0
                ? percent(BigDecimal.ONE.subtract(nav.divide(peak, MC))).max(BigDecimal.ZERO)
                : BigDecimal.ZERO;
    }

    private String engineState(String market) {
        return ("KR".equals(market) ? krState.isAutoTrading() : usState.isAutoTrading())
                ? "RUNNING"
                : "STOPPED";
    }

    private Instant micros(Instant time) {
        return time.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    private boolean recent(Instant time) {
        return time != null
                && !time.isAfter(Instant.now())
                && !time.isBefore(Instant.now().minusSeconds(90));
    }

    private String currency(String market) {
        return "KR".equals(market) ? "KRW" : "USD";
    }

    private void market(String value) {
        if (!"KR".equals(value) && !"US".equals(value)) throw bad("KR 또는 US 시장만 지원합니다.");
    }

    private void identity(String user) {
        if (user == null || user.isBlank() || "unknown".equals(user))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException failure(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
