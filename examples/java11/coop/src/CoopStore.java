package dev.lyn.compiled;

import static dev.lyn.util.Java8.linkedMap;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Thread-safe in-memory store for BayaniCoop Member Portal (Java 11, zero external deps). */
public final class CoopStore {
    private static final double DIVIDEND_RATE = 0.085;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    private static final Set<Integer> TERMS = Set.of(6, 12, 18, 24);

    private static final List<Map<String, Object>> MEMBERS = new ArrayList<>();
    private static final List<Map<String, Object>> LEDGER = new ArrayList<>();
    private static final List<Map<String, Object>> LOANS = new ArrayList<>();
    private static final List<Map<String, Object>> REQUESTS = new ArrayList<>();
    private static final List<Map<String, Object>> HISTORY = new ArrayList<>();
    private static final AtomicInteger TX_SEQ = new AtomicInteger(1000);
    private static final AtomicInteger LOAN_SEQ = new AtomicInteger(25);
    private static final AtomicInteger REQ_SEQ = new AtomicInteger(105);

    /** Auto-active as Elena Cruz (Board Chair) on first visit so visitors experience the portal immediately. */
    private static String activeMemberId = "elena";

    static {
        reset();
    }

    private CoopStore() {}

    public static synchronized void reset() {
        List.of(MEMBERS, LEDGER, LOANS, REQUESTS, HISTORY).forEach(List::clear);
        TX_SEQ.set(1000);
        LOAN_SEQ.set(25);
        REQ_SEQ.set(105);
        activeMemberId = "elena";

        addMember("elena", "COOP-001", "Elena Cruz", "EC", "elena@bayanicoop.ph", "director", "Board Chair", true, 85000.0, 42500.0, "Full officer approvals, board governance, and member treasury.");
        addMember("marco", "COOP-002", "Marco Villanueva", "MV", "marco@bayanicoop.ph", "officer", "Loan Officer", true, 48000.0, 28400.0, "Reviews member loan applications, co-maker eligibility, and releases.");
        addMember("carla", "COOP-003", "Carla Mendoza", "CM", "carla@bayanicoop.ph", "member", "Regular Member", false, 24000.0, 16800.0, "Standard member account for savings deposits, loans, and dividends.");
        addMember("david", "COOP-004", "David Bautista", "DB", "david@bayanicoop.ph", "treasurer", "Cooperative Treasurer", true, 62000.0, 35200.0, "Oversees cooperative liquidity, share capital ledgers, and approvals.");

        // Active and pending loans
        seedLoan("LN-2026-014", "elena", "Salary Loan", 30000.0, 18500.0, 12, "david", "Home office solar upgrade", "active", "David Bautista");
        seedLoan("LN-2026-019", "carla", "Emergency Loan", 15000.0, 11250.0, 6, "marco", "Medical clinic coverage", "active", "Elena Cruz");
        seedLoan("LN-2026-024", "carla", "Appliance & Solar Loan", 25000.0, 25000.0, 12, "marco", "Hybrid inverter backup kit", "pending", "");
        seedLoan("LN-2026-025", "marco", "Education Assistance", 40000.0, 40000.0, 18, "elena", "Postgraduate tuition fee", "pending", "");

        // Pending officer governance / CBU requests
        REQUESTS.add(linkedMap(
            "id", "APR-101", "category", "Membership Signup", "memberId", "prospect-1",
            "applicantName", "Mateo Lim", "detail", "IT Operations · Initial CBU Pledge " + peso(5000.0),
            "amount", 5000.0, "amountFmt", peso(5000.0), "status", "pending", "reviewedBy", "", "remarks", ""
        ));
        REQUESTS.add(linkedMap(
            "id", "APR-102", "category", "CBU Subscription", "memberId", "carla",
            "applicantName", "Carla Mendoza", "detail", "Additional Share Capital (CBU) subscription",
            "amount", 5000.0, "amountFmt", peso(5000.0), "status", "pending", "reviewedBy", "", "remarks", ""
        ));

        // Seeded member ledger entries (newest first)
        seedLedger("2026-05-12", "elena", "Regular Savings", "deposit", 6500.0, 42500.0, "Payroll savings allotment");
        seedLedger("2026-05-05", "elena", "Share Capital (CBU)", "deposit", 5000.0, 85000.0, "Monthly CBU share build-up");
        seedLedger("2026-04-28", "elena", "Loan Repayment", "loan", -2800.0, 18500.0, "LN-2026-014 monthly amortization");
        seedLedger("2026-04-15", "elena", "Regular Savings", "withdrawal", -3000.0, 36000.0, "ATM cash transfer");

        seedLedger("2026-05-11", "marco", "Regular Savings", "deposit", 4200.0, 28400.0, "Payroll savings allotment");
        seedLedger("2026-05-01", "marco", "Share Capital (CBU)", "deposit", 3000.0, 48000.0, "Quarterly CBU contribution");

        seedLedger("2026-05-10", "carla", "Regular Savings", "deposit", 2500.0, 16800.0, "Bi-weekly savings deposit");
        seedLedger("2026-05-02", "carla", "Loan Repayment", "loan", -2650.0, 11250.0, "LN-2026-019 installment");
        seedLedger("2026-04-20", "carla", "Share Capital (CBU)", "deposit", 2000.0, 24000.0, "Share capital top-up");

        seedLedger("2026-05-12", "david", "Regular Savings", "deposit", 8000.0, 35200.0, "Treasury deposit transfer");
        seedLedger("2026-05-03", "david", "Share Capital (CBU)", "deposit", 4000.0, 62000.0, "Monthly CBU contribution");

        HISTORY.add(linkedMap(
            "id", "HIS-1", "itemRef", "LN-2026-019", "title", "Emergency Loan (Carla Mendoza)",
            "decision", "approved", "reviewer", "Elena Cruz", "remarks", "Co-maker verified and CBU ratio healthy."
        ));
    }

    private static void addMember(
        String id, String code, String name, String initials, String email,
        String role, String roleTitle, boolean isOfficer, double shareCapital, double savings, String bio
    ) {
        MEMBERS.add(linkedMap(
            "id", id,
            "code", code,
            "name", name,
            "initials", initials,
            "email", email,
            "role", role,
            "roleTitle", roleTitle,
            "isOfficer", isOfficer,
            "shareCapital", shareCapital,
            "savings", savings,
            "bio", bio
        ));
    }

    private static void seedLoan(
        String loanNo, String borrowerId, String loanType, double principal, double balance,
        int termMonths, String coMakerId, String purpose, String status, String reviewedBy
    ) {
        LOANS.add(loan(loanNo, borrowerId, loanType, principal, balance, termMonths, coMakerId, purpose, status, reviewedBy));
    }

    private static Map<String, Object> loan(
        String loanNo, String borrowerId, String loanType, double principal, double balance,
        int termMonths, String coMakerId, String purpose, String status, String reviewedBy
    ) {
        return linkedMap(
            "id", loanNo,
            "borrowerId", borrowerId,
            "borrowerName", memberName(borrowerId),
            "loanType", loanType,
            "principal", principal,
            "principalFmt", peso(principal),
            "balance", balance,
            "balanceFmt", peso(balance),
            "termMonths", termMonths,
            "monthlyFmt", peso(calcMonthly(principal, termMonths)),
            "coMakerId", coMakerId,
            "coMakerName", memberName(coMakerId),
            "purpose", purpose,
            "status", status,
            "reviewedBy", reviewedBy,
            "remarks", ""
        );
    }

    private static void seedLedger(String date, String memberId, String account, String type, double amount, double balanceAfter, String note) {
        LEDGER.add(ledgerEntry(date, memberId, account, type, amount, balanceAfter, note));
    }

    /** Writes a transaction of today at the top of the ledger. */
    private static void post(String memberId, String account, String type, double amount, double balanceAfter, String note) {
        LEDGER.add(0, ledgerEntry(DATE_FMT.format(Instant.now()), memberId, account, type, amount, balanceAfter, note));
    }

    private static Map<String, Object> ledgerEntry(
        String date, String memberId, String account, String type, double amount, double balanceAfter, String note
    ) {
        return linkedMap(
            "id", "TX-" + TX_SEQ.incrementAndGet(),
            "date", date,
            "memberId", memberId,
            "memberName", memberName(memberId),
            "account", account,
            "type", type,
            "amount", amount,
            "amountFmt", (amount >= 0 ? "+" : "-") + peso(Math.abs(amount)),
            "isCredit", amount >= 0,
            "balanceAfterFmt", peso(balanceAfter),
            "note", note
        );
    }

    public static String peso(double amount) {
        return String.format(Locale.US, "\u20B1%,.2f", amount);
    }

    private static double calcMonthly(double principal, int months) {
        var term = Math.max(1, months);
        var totalInterest = principal * 0.01 * term;
        return (principal + totalInterest) / term;
    }

    /** The first row whose key has this value. */
    private static Optional<Map<String, Object>> find(List<Map<String, Object>> rows, String key, String value) {
        return rows.stream().filter(has(key, value)).findFirst();
    }

    private static Predicate<Map<String, Object>> has(String key, String value) {
        return row -> row.get(key).equals(value);
    }

    private static List<Map<String, Object>> copies(Stream<Map<String, Object>> rows) {
        return rows.map(LinkedHashMap::new).collect(Collectors.toList());
    }

    private static String text(Map<String, Object> row, String key) {
        return String.valueOf(row.get(key));
    }

    private static double amount(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).doubleValue();
    }

    /** Adds to a balance of a member and returns the new one. */
    private static double addTo(Map<String, Object> member, String balance, double amount) {
        var next = amount(member, balance) + amount;
        member.put(balance, next);
        return next;
    }

    private static Map<String, Object> rawMember(String id) {
        return find(MEMBERS, "id", id).orElseGet(() -> MEMBERS.get(0));
    }

    private static String memberName(String id) {
        return find(MEMBERS, "id", id).map(m -> text(m, "name")).orElse("Coop Member");
    }

    private static Map<String, Object> enrichMember(Map<String, Object> member) {
        var loans = LOANS.stream().filter(has("borrowerId", text(member, "id"))).collect(Collectors.toList());
        var active = loans.stream().filter(has("status", "active")).collect(Collectors.toList());
        var pending = (int) loans.stream().filter(has("status", "pending")).count();
        var loanBalance = active.stream().mapToDouble(ln -> amount(ln, "balance")).sum();
        var cbu = amount(member, "shareCapital");
        var savings = amount(member, "savings");
        var dividend = cbu * DIVIDEND_RATE;

        var out = new LinkedHashMap<>(member);
        out.put("shareCapitalFmt", peso(cbu));
        out.put("savingsFmt", peso(savings));
        out.put("activeLoanBalance", loanBalance);
        out.put("activeLoanBalanceFmt", peso(loanBalance));
        out.put("activeLoansCount", active.size());
        out.put("pendingLoansCount", pending);
        out.put("estimatedDividend", dividend);
        out.put("estimatedDividendFmt", peso(dividend));
        out.put("netEquityFmt", peso(cbu + savings - loanBalance));
        out.put("dividendRateLabel", "8.5% est. p.a.");
        return out;
    }

    public static synchronized Map<String, Object> currentMember() {
        return enrichMember(rawMember(activeMemberId));
    }

    public static synchronized List<Map<String, Object>> personas() {
        return MEMBERS.stream().map(CoopStore::enrichMember).collect(Collectors.toList());
    }

    public static synchronized List<Map<String, Object>> coMakerOptions() {
        return MEMBERS.stream()
            .filter(Predicate.not(has("id", activeMemberId)))
            .map(CoopStore::enrichMember)
            .collect(Collectors.toList());
    }

    public static synchronized Map<String, Object> switchPersona(String memberId) {
        var member = find(MEMBERS, "id", memberId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown demo persona: " + memberId));
        activeMemberId = memberId;
        return enrichMember(member);
    }

    public static synchronized List<Map<String, Object>> memberLedger() {
        return copies(LEDGER.stream().filter(has("memberId", activeMemberId)));
    }

    public static synchronized List<Map<String, Object>> memberLoans() {
        return copies(LOANS.stream().filter(has("borrowerId", activeMemberId)));
    }

    public static synchronized List<Map<String, Object>> pendingLoans() {
        return copies(LOANS.stream().filter(has("status", "pending")));
    }

    public static synchronized List<Map<String, Object>> pendingRequests() {
        return copies(REQUESTS.stream().filter(has("status", "pending")));
    }

    public static synchronized List<Map<String, Object>> reviewedHistory() {
        return copies(HISTORY.stream());
    }

    public static synchronized int pendingApprovalsCount() {
        return pendingLoans().size() + pendingRequests().size();
    }

    public static synchronized Map<String, Object> recordSavingsTx(String account, String txType, double amount, String note) {
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero.");
        }
        if (amount > 500000.0) {
            throw new IllegalArgumentException("Single transaction limit is " + peso(500000.0) + ".");
        }
        var member = rawMember(activeMemberId);
        var isCbu = "cbu".equals(account);
        var isWithdrawal = "withdrawal".equals(txType);

        if (isWithdrawal && isCbu) {
            throw new IllegalStateException("Share Capital (CBU) cannot be withdrawn while membership is active. Choose Regular Savings.");
        }
        var available = amount(member, "savings");
        if (isWithdrawal && amount > available) {
            throw new IllegalStateException("Insufficient Regular Savings balance (" + peso(available) + " available).");
        }

        var accountName = isCbu ? "Share Capital (CBU)" : "Regular Savings";
        var signed = isWithdrawal ? -amount : amount;
        var balance = addTo(member, isCbu ? "shareCapital" : "savings", signed);
        var defaultNote = isWithdrawal ? "Member savings withdrawal" : "Member " + accountName + " deposit";
        post(activeMemberId, accountName, isWithdrawal ? "withdrawal" : "deposit", signed, balance, blankTo(note, defaultNote));
        return enrichMember(member);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    public static synchronized List<Map<String, Object>> applyForLoan(
        String loanType, double principal, int termMonths, String coMakerId, String purpose
    ) {
        if (Double.isNaN(principal) || principal < 1000.0 || principal > 250000.0) {
            throw new IllegalArgumentException("Loan principal must be between " + peso(1000.0) + " and " + peso(250000.0) + ".");
        }
        var term = TERMS.contains(termMonths) ? termMonths : 12;
        var coMaker = blankTo(coMakerId, activeMemberId);
        if (coMaker.equals(activeMemberId)) {
            throw new IllegalArgumentException("Please select a fellow cooperative member as your Co-Maker.");
        }
        var cleanPurpose = blankTo(purpose, "");
        if (cleanPurpose.length() < 4) {
            throw new IllegalArgumentException("Please describe the loan purpose (at least 4 characters).");
        }
        LOANS.add(0, loan(
            "LN-2026-0" + LOAN_SEQ.incrementAndGet(), activeMemberId, blankTo(loanType, "Salary Loan"),
            principal, principal, term, coMaker, cleanPurpose, "pending", ""
        ));
        return memberLoans();
    }

    /** The active member, who must be an officer. */
    private static Map<String, Object> requireOfficer(String refusal) {
        var actor = rawMember(activeMemberId);
        if (!Boolean.TRUE.equals(actor.get("isOfficer"))) throw new IllegalStateException(refusal);
        return actor;
    }

    public static synchronized List<Map<String, Object>> reviewLoan(String loanId, String decision, String remarks) {
        var actor = requireOfficer("Only cooperative officers (Elena, Marco, or David) can approve or decline loans.");
        var loan = find(LOANS, "id", loanId)
            .orElseThrow(() -> new IllegalArgumentException("Loan application not found: " + loanId));
        var approved = "approved".equals(decision);
        var cleanRemarks = blankTo(remarks, approved ? "Verified CBU and co-maker backing." : "Declined after credit committee review.");

        loan.put("status", approved ? "active" : "declined");
        loan.put("reviewedBy", actor.get("name"));
        loan.put("remarks", cleanRemarks);
        if (approved) {
            var borrower = rawMember(text(loan, "borrowerId"));
            var principal = amount(loan, "principal");
            post(text(borrower, "id"), "Loan Disbursement", "deposit", principal, addTo(borrower, "savings", principal),
                loan.get("id") + " (" + loan.get("loanType") + ") credited to savings");
        }
        remember(loan, loan.get("loanType") + " (" + loan.get("borrowerName") + " · " + loan.get("principalFmt") + ")",
            approved, actor, cleanRemarks);
        return pendingLoans();
    }

    public static synchronized List<Map<String, Object>> reviewRequest(String reqId, String decision, String remarks) {
        var actor = requireOfficer("Only cooperative officers (Elena, Marco, or David) can review member requests.");
        var request = find(REQUESTS, "id", reqId)
            .orElseThrow(() -> new IllegalArgumentException("Request not found: " + reqId));
        var approved = "approved".equals(decision);
        var cleanRemarks = blankTo(remarks, approved ? "Approved by officer queue." : "Declined pending further documents.");

        request.put("status", approved ? "approved" : "declined");
        request.put("reviewedBy", actor.get("name"));
        request.put("remarks", cleanRemarks);
        if (approved && "CBU Subscription".equals(request.get("category"))) {
            var member = rawMember(text(request, "memberId"));
            var subscribed = amount(request, "amount");
            post(text(member, "id"), "Share Capital (CBU)", "deposit", subscribed, addTo(member, "shareCapital", subscribed),
                request.get("id") + " CBU subscription approved");
        }
        remember(request, request.get("category") + " (" + request.get("applicantName") + ")", approved, actor, cleanRemarks);
        return pendingRequests();
    }

    /** Puts a decision at the top of the history. */
    private static void remember(Map<String, Object> item, String title, boolean approved, Map<String, Object> actor, String remarks) {
        HISTORY.add(0, linkedMap(
            "id", "HIS-" + REQ_SEQ.incrementAndGet(),
            "itemRef", item.get("id"),
            "title", title,
            "decision", approved ? "approved" : "declined",
            "reviewer", actor.get("name"),
            "remarks", remarks
        ));
    }

    public static synchronized Map<String, Object> apiDashboard() {
        return linkedMap(
            "member", currentMember(),
            "pendingApprovals", pendingApprovalsCount(),
            "loans", memberLoans(),
            "recentLedger", memberLedger()
        );
    }
}
