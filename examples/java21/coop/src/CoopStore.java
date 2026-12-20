package dev.lyn.compiled;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory store for BayaniCoop Member Portal (Java 21, zero external deps). */
public final class CoopStore {
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    private static final Set<Integer> TERMS = Set.of(6, 12, 18, 24);

    private static final List<Member> MEMBERS = new ArrayList<>();
    private static final List<LedgerEntry> LEDGER = new ArrayList<>();
    private static final List<Loan> LOANS = new ArrayList<>();
    private static final List<MemberRequest> REQUESTS = new ArrayList<>();
    private static final List<Review> HISTORY = new ArrayList<>();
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

        MEMBERS.addAll(List.of(
            new Member("elena", "COOP-001", "Elena Cruz", "EC", "elena@bayanicoop.ph", "director", "Board Chair", true, 85000.0, 42500.0,
                "Full officer approvals, board governance, and member treasury."),
            new Member("marco", "COOP-002", "Marco Villanueva", "MV", "marco@bayanicoop.ph", "officer", "Loan Officer", true, 48000.0, 28400.0,
                "Reviews member loan applications, co-maker eligibility, and releases."),
            new Member("carla", "COOP-003", "Carla Mendoza", "CM", "carla@bayanicoop.ph", "member", "Regular Member", false, 24000.0, 16800.0,
                "Standard member account for savings deposits, loans, and dividends."),
            new Member("david", "COOP-004", "David Bautista", "DB", "david@bayanicoop.ph", "treasurer", "Cooperative Treasurer", true, 62000.0, 35200.0,
                "Oversees cooperative liquidity, share capital ledgers, and approvals.")
        ));

        // Active and pending loans
        seedLoan("LN-2026-014", "elena", "Salary Loan", 30000.0, 18500.0, 12, "david", "Home office solar upgrade", "active", "David Bautista");
        seedLoan("LN-2026-019", "carla", "Emergency Loan", 15000.0, 11250.0, 6, "marco", "Medical clinic coverage", "active", "Elena Cruz");
        seedLoan("LN-2026-024", "carla", "Appliance & Solar Loan", 25000.0, 25000.0, 12, "marco", "Hybrid inverter backup kit", "pending", "");
        seedLoan("LN-2026-025", "marco", "Education Assistance", 40000.0, 40000.0, 18, "elena", "Postgraduate tuition fee", "pending", "");

        // Pending officer governance / CBU requests
        REQUESTS.add(MemberRequest.pending("APR-101", "Membership Signup", "prospect-1", "Mateo Lim",
            "IT Operations · Initial CBU Pledge " + peso(5000.0), 5000.0));
        REQUESTS.add(MemberRequest.pending("APR-102", "CBU Subscription", "carla", "Carla Mendoza",
            "Additional Share Capital (CBU) subscription", 5000.0));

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

        HISTORY.add(new Review(
            "HIS-1", "LN-2026-019", "Emergency Loan (Carla Mendoza)",
            "approved", "Elena Cruz", "Co-maker verified and CBU ratio healthy."
        ));
    }

    private static void seedLoan(
        String loanNo, String borrowerId, String loanType, double principal, double balance,
        int termMonths, String coMakerId, String purpose, String status, String reviewedBy
    ) {
        LOANS.add(Loan.of(
            loanNo, member(borrowerId), loanType, principal, balance, termMonths,
            coMakerId, memberName(coMakerId), purpose, status, reviewedBy
        ));
    }

    private static void seedLedger(String date, String memberId, String account, String type, double amount, double balanceAfter, String note) {
        LEDGER.add(LedgerEntry.of(nextTx(), date, member(memberId), account, type, amount, balanceAfter, note));
    }

    /** Writes a deposit or withdrawal of today at the top of the ledger. */
    private static void post(Member member, String account, double amount, double balanceAfter, String note) {
        var type = amount < 0 ? "withdrawal" : "deposit";
        LEDGER.addFirst(LedgerEntry.of(nextTx(), DATE_FMT.format(Instant.now()), member, account, type, amount, balanceAfter, note));
    }

    private static String nextTx() {
        return "TX-" + TX_SEQ.incrementAndGet();
    }

    public static String peso(double amount) {
        return String.format(Locale.US, "\u20B1%,.2f", amount);
    }

    private static Optional<Member> findMember(String id) {
        return MEMBERS.stream().filter(m -> m.id().equals(id)).findFirst();
    }

    private static Member member(String id) {
        return findMember(id).orElseGet(MEMBERS::getFirst);
    }

    private static String memberName(String id) {
        return findMember(id).map(Member::name).orElse("Coop Member");
    }

    /** Puts a member's new balances in place of the old ones. */
    private static Member save(Member member) {
        MEMBERS.replaceAll(m -> m.id().equals(member.id()) ? member : m);
        return member;
    }

    private static MemberAccount account(Member member) {
        return MemberAccount.of(member, LOANS.stream().filter(ln -> ln.borrowerId().equals(member.id())).toList());
    }

    public static synchronized MemberAccount currentMember() {
        return account(member(activeMemberId));
    }

    public static synchronized List<MemberAccount> personas() {
        return MEMBERS.stream().map(CoopStore::account).toList();
    }

    public static synchronized List<MemberAccount> coMakerOptions() {
        return MEMBERS.stream().filter(m -> !m.id().equals(activeMemberId)).map(CoopStore::account).toList();
    }

    public static synchronized MemberAccount switchPersona(String memberId) {
        var member = findMember(memberId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown demo persona: " + memberId));
        activeMemberId = memberId;
        return account(member);
    }

    public static synchronized List<LedgerEntry> memberLedger() {
        return LEDGER.stream().filter(tx -> tx.memberId().equals(activeMemberId)).toList();
    }

    public static synchronized List<Loan> memberLoans() {
        return LOANS.stream().filter(ln -> ln.borrowerId().equals(activeMemberId)).toList();
    }

    public static synchronized List<Loan> pendingLoans() {
        return LOANS.stream().filter(Application::isPending).toList();
    }

    public static synchronized List<MemberRequest> pendingRequests() {
        return REQUESTS.stream().filter(Application::isPending).toList();
    }

    public static synchronized List<Review> reviewedHistory() {
        return List.copyOf(HISTORY);
    }

    public static synchronized int pendingApprovalsCount() {
        return pendingLoans().size() + pendingRequests().size();
    }

    public static synchronized ApprovalQueue approvalQueue() {
        return new ApprovalQueue(pendingApprovalsCount(), pendingLoans(), pendingRequests());
    }

    public static synchronized MemberAccount recordSavingsTx(String account, String txType, double amount, String note) {
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero.");
        }
        if (amount > 500000.0) {
            throw new IllegalArgumentException("Single transaction limit is " + peso(500000.0) + ".");
        }
        var member = member(activeMemberId);
        var isCbu = "cbu".equals(account);
        var isWithdrawal = "withdrawal".equals(txType);

        if (isWithdrawal && isCbu) {
            throw new IllegalStateException("Share Capital (CBU) cannot be withdrawn while membership is active. Choose Regular Savings.");
        }
        if (isWithdrawal && amount > member.savings()) {
            throw new IllegalStateException("Insufficient Regular Savings balance (" + peso(member.savings()) + " available).");
        }

        if (isCbu) {
            var updated = save(member.addShareCapital(amount));
            post(updated, "Share Capital (CBU)", amount, updated.shareCapital(), blankTo(note, "Member Share Capital (CBU) deposit"));
        } else if (isWithdrawal) {
            var updated = save(member.addSavings(-amount));
            post(updated, "Regular Savings", -amount, updated.savings(), blankTo(note, "Member savings withdrawal"));
        } else {
            var updated = save(member.addSavings(amount));
            post(updated, "Regular Savings", amount, updated.savings(), blankTo(note, "Member Regular Savings deposit"));
        }
        return currentMember();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    public static synchronized List<Loan> applyForLoan(
        String loanType, double principal, int termMonths, String coMakerId, String purpose
    ) {
        if (Double.isNaN(principal) || principal < 1000.0 || principal > 250000.0) {
            throw new IllegalArgumentException("Loan principal must be between " + peso(1000.0) + " and " + peso(250000.0) + ".");
        }
        var coMaker = blankTo(coMakerId, activeMemberId);
        if (coMaker.equals(activeMemberId)) {
            throw new IllegalArgumentException("Please select a fellow cooperative member as your Co-Maker.");
        }
        var cleanPurpose = blankTo(purpose, "");
        if (cleanPurpose.length() < 4) {
            throw new IllegalArgumentException("Please describe the loan purpose (at least 4 characters).");
        }
        LOANS.addFirst(Loan.of(
            "LN-2026-0" + LOAN_SEQ.incrementAndGet(), member(activeMemberId), blankTo(loanType, "Salary Loan"),
            principal, principal, TERMS.contains(termMonths) ? termMonths : 12,
            coMaker, memberName(coMaker), cleanPurpose, "pending", ""
        ));
        return memberLoans();
    }

    /** The active member, who must be an officer. */
    private static Member requireOfficer(String refusal) {
        var actor = member(activeMemberId);
        if (!actor.isOfficer()) throw new IllegalStateException(refusal);
        return actor;
    }

    public static synchronized List<Loan> reviewLoan(String loanId, String decision, String remarks) {
        var actor = requireOfficer("Only cooperative officers (Elena, Marco, or David) can approve or decline loans.");
        var loan = LOANS.stream().filter(ln -> ln.id().equals(loanId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Loan application not found: " + loanId));
        var approved = "approved".equals(decision);
        var reviewed = loan.reviewed(approved ? "active" : "declined", actor.name(),
            blankTo(remarks, approved ? "Verified CBU and co-maker backing." : "Declined after credit committee review."));
        LOANS.replaceAll(ln -> ln.equals(loan) ? reviewed : ln);
        if (approved) payOut(reviewed);
        remember(reviewed, approved, actor, reviewed.remarks());
        return pendingLoans();
    }

    public static synchronized List<MemberRequest> reviewRequest(String reqId, String decision, String remarks) {
        var actor = requireOfficer("Only cooperative officers (Elena, Marco, or David) can review member requests.");
        var request = REQUESTS.stream().filter(rq -> rq.id().equals(reqId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Request not found: " + reqId));
        var approved = "approved".equals(decision);
        var reviewed = request.reviewed(approved ? "approved" : "declined", actor.name(),
            blankTo(remarks, approved ? "Approved by officer queue." : "Declined pending further documents."));
        REQUESTS.replaceAll(rq -> rq.equals(request) ? reviewed : rq);
        if (approved) payOut(reviewed);
        remember(reviewed, approved, actor, reviewed.remarks());
        return pendingRequests();
    }

    /** Books what an approval moves: a loan goes to the savings, a subscription to the share capital. */
    private static void payOut(Application approved) {
        switch (approved) {
            case Loan loan -> {
                var borrower = save(member(loan.borrowerId()).addSavings(loan.principal()));
                post(borrower, "Loan Disbursement", loan.principal(), borrower.savings(),
                    loan.id() + " (" + loan.loanType() + ") credited to savings");
            }
            case MemberRequest request when request.isSubscription() -> {
                var member = save(member(request.memberId()).addShareCapital(request.amount()));
                post(member, "Share Capital (CBU)", request.amount(), member.shareCapital(),
                    request.id() + " CBU subscription approved");
            }
            case MemberRequest signup -> {} // Nothing to book: a new member has no account yet.
        }
    }

    /** Puts a decision at the top of the history. */
    private static void remember(Application item, boolean approved, Member actor, String remarks) {
        HISTORY.addFirst(new Review(
            "HIS-" + REQ_SEQ.incrementAndGet(), item.id(), title(item),
            approved ? "approved" : "declined", actor.name(), remarks
        ));
    }

    private static String title(Application item) {
        return switch (item) {
            case Loan loan -> loan.loanType() + " (" + loan.borrowerName() + " · " + loan.principalFmt() + ")";
            case MemberRequest request -> request.category() + " (" + request.applicantName() + ")";
        };
    }

    public static synchronized Dashboard apiDashboard() {
        return new Dashboard(currentMember(), pendingApprovalsCount(), memberLoans(), memberLedger());
    }
}
