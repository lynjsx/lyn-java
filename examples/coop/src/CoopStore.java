package dev.lyn.compiled;

import dev.lyn.util.Java8;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory store for BayaniCoop Member Portal (Java 8+ compatible, zero external deps). */
public final class CoopStore {
    private static final double DIVIDEND_RATE = 0.085;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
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
        MEMBERS.clear();
        LEDGER.clear();
        LOANS.clear();
        REQUESTS.clear();
        HISTORY.clear();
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
        REQUESTS.add(Java8.linkedMap(
            "id", "APR-101", "category", "Membership Signup", "memberId", "prospect-1",
            "applicantName", "Mateo Lim", "detail", "IT Operations · Initial CBU Pledge " + peso(5000.0),
            "amount", 5000.0, "amountFmt", peso(5000.0), "status", "pending", "reviewedBy", "", "remarks", ""
        ));
        REQUESTS.add(Java8.linkedMap(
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

        HISTORY.add(Java8.linkedMap(
            "id", "HIS-1", "itemRef", "LN-2026-019", "title", "Emergency Loan (Carla Mendoza)",
            "decision", "approved", "reviewer", "Elena Cruz", "remarks", "Co-maker verified and CBU ratio healthy."
        ));
    }

    private static void addMember(
        String id, String code, String name, String initials, String email,
        String role, String roleTitle, boolean isOfficer, double shareCapital, double savings, String bio
    ) {
        MEMBERS.add(Java8.linkedMap(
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
        double monthly = calcMonthly(principal, termMonths);
        LOANS.add(Java8.linkedMap(
            "id", loanNo,
            "borrowerId", borrowerId,
            "borrowerName", memberName(borrowerId),
            "loanType", loanType,
            "principal", principal,
            "principalFmt", peso(principal),
            "balance", balance,
            "balanceFmt", peso(balance),
            "termMonths", termMonths,
            "monthlyFmt", peso(monthly),
            "coMakerId", coMakerId,
            "coMakerName", memberName(coMakerId),
            "purpose", purpose,
            "status", status,
            "reviewedBy", reviewedBy,
            "remarks", ""
        ));
    }

    private static void seedLedger(String date, String memberId, String account, String type, double amount, double balanceAfter, String note) {
        String ref = "TX-" + TX_SEQ.incrementAndGet();
        LEDGER.add(Java8.linkedMap(
            "id", ref,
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
        ));
    }

    public static String peso(double amount) {
        return String.format(Locale.US, "\u20B1%,.2f", amount);
    }

    private static double calcMonthly(double principal, int months) {
        int m = Math.max(1, months);
        double totalInterest = principal * 0.01 * m;
        return (principal + totalInterest) / m;
    }

    private static Map<String, Object> rawMember(String id) {
        for (Map<String, Object> m : MEMBERS) {
            if (id != null && id.equals(m.get("id"))) return m;
        }
        return MEMBERS.get(0);
    }

    private static String memberName(String id) {
        for (Map<String, Object> m : MEMBERS) {
            if (id != null && id.equals(m.get("id"))) return String.valueOf(m.get("name"));
        }
        return "Coop Member";
    }

    private static Map<String, Object> enrichMember(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>(m);
        String id = String.valueOf(m.get("id"));
        double cbu = ((Number) m.get("shareCapital")).doubleValue();
        double sav = ((Number) m.get("savings")).doubleValue();
        double loanBal = 0.0;
        int activeLoans = 0;
        int pendingLoans = 0;
        for (Map<String, Object> ln : LOANS) {
            if (id.equals(ln.get("borrowerId"))) {
                if ("active".equals(ln.get("status"))) {
                    loanBal += ((Number) ln.get("balance")).doubleValue();
                    activeLoans++;
                } else if ("pending".equals(ln.get("status"))) {
                    pendingLoans++;
                }
            }
        }
        double estDividend = cbu * DIVIDEND_RATE;
        double netEquity = (cbu + sav) - loanBal;
        out.put("shareCapitalFmt", peso(cbu));
        out.put("savingsFmt", peso(sav));
        out.put("activeLoanBalance", loanBal);
        out.put("activeLoanBalanceFmt", peso(loanBal));
        out.put("activeLoansCount", activeLoans);
        out.put("pendingLoansCount", pendingLoans);
        out.put("estimatedDividend", estDividend);
        out.put("estimatedDividendFmt", peso(estDividend));
        out.put("netEquityFmt", peso(netEquity));
        out.put("dividendRateLabel", "8.5% est. p.a.");
        return out;
    }

    public static synchronized Map<String, Object> currentMember() {
        return enrichMember(rawMember(activeMemberId));
    }

    public static synchronized List<Map<String, Object>> personas() {
        List<Map<String, Object>> out = new ArrayList<>(MEMBERS.size());
        for (Map<String, Object> m : MEMBERS) out.add(enrichMember(m));
        return out;
    }

    public static synchronized List<Map<String, Object>> coMakerOptions() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : MEMBERS) {
            if (!activeMemberId.equals(m.get("id"))) {
                out.add(enrichMember(m));
            }
        }
        return out;
    }

    public static synchronized Map<String, Object> switchPersona(String memberId) {
        for (Map<String, Object> m : MEMBERS) {
            if (memberId != null && memberId.equals(m.get("id"))) {
                activeMemberId = memberId;
                return enrichMember(m);
            }
        }
        throw new IllegalArgumentException("Unknown demo persona: " + memberId);
    }

    public static synchronized List<Map<String, Object>> memberLedger() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> tx : LEDGER) {
            if (activeMemberId.equals(tx.get("memberId"))) {
                out.add(new LinkedHashMap<>(tx));
            }
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> memberLoans() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> ln : LOANS) {
            if (activeMemberId.equals(ln.get("borrowerId"))) {
                out.add(new LinkedHashMap<>(ln));
            }
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> pendingLoans() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> ln : LOANS) {
            if ("pending".equals(ln.get("status"))) {
                out.add(new LinkedHashMap<>(ln));
            }
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> pendingRequests() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : REQUESTS) {
            if ("pending".equals(r.get("status"))) {
                out.add(new LinkedHashMap<>(r));
            }
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> reviewedHistory() {
        List<Map<String, Object>> out = new ArrayList<>(HISTORY.size());
        for (Map<String, Object> h : HISTORY) out.add(new LinkedHashMap<>(h));
        return out;
    }

    public static synchronized int pendingApprovalsCount() {
        int n = 0;
        for (Map<String, Object> ln : LOANS) if ("pending".equals(ln.get("status"))) n++;
        for (Map<String, Object> r : REQUESTS) if ("pending".equals(r.get("status"))) n++;
        return n;
    }

    public static synchronized Map<String, Object> recordSavingsTx(String account, String txType, double amount, String note) {
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero.");
        }
        if (amount > 500000.0) {
            throw new IllegalArgumentException("Single transaction limit is " + peso(500000.0) + ".");
        }
        Map<String, Object> m = rawMember(activeMemberId);
        String acct = "cbu".equals(account) ? "Share Capital (CBU)" : "Regular Savings";
        boolean isWithdrawal = "withdrawal".equals(txType);

        if (isWithdrawal && "cbu".equals(account)) {
            throw new IllegalStateException("Share Capital (CBU) cannot be withdrawn while membership is active. Choose Regular Savings.");
        }

        double newBal;
        double signedAmt;
        if ("cbu".equals(account)) {
            double cur = ((Number) m.get("shareCapital")).doubleValue();
            newBal = cur + amount;
            m.put("shareCapital", newBal);
            signedAmt = amount;
        } else {
            double cur = ((Number) m.get("savings")).doubleValue();
            if (isWithdrawal) {
                if (amount > cur) {
                    throw new IllegalStateException("Insufficient Regular Savings balance (" + peso(cur) + " available).");
                }
                newBal = cur - amount;
                signedAmt = -amount;
            } else {
                newBal = cur + amount;
                signedAmt = amount;
            }
            m.put("savings", newBal);
        }

        String ref = "TX-" + TX_SEQ.incrementAndGet();
        String cleanNote = (note == null || note.trim().isEmpty())
            ? (isWithdrawal ? "Member savings withdrawal" : ("Member " + acct + " deposit"))
            : note.trim();

        LEDGER.add(0, Java8.linkedMap(
            "id", ref,
            "date", DATE_FMT.format(Instant.now()),
            "memberId", activeMemberId,
            "memberName", m.get("name"),
            "account", acct,
            "type", isWithdrawal ? "withdrawal" : "deposit",
            "amount", signedAmt,
            "amountFmt", (signedAmt >= 0 ? "+" : "-") + peso(Math.abs(signedAmt)),
            "isCredit", signedAmt >= 0,
            "balanceAfterFmt", peso(newBal),
            "note", cleanNote
        ));
        return enrichMember(m);
    }

    public static synchronized List<Map<String, Object>> applyForLoan(
        String loanType, double principal, int termMonths, String coMakerId, String purpose
    ) {
        if (Double.isNaN(principal) || principal < 1000.0 || principal > 250000.0) {
            throw new IllegalArgumentException("Loan principal must be between " + peso(1000.0) + " and " + peso(250000.0) + ".");
        }
        int term = (termMonths == 6 || termMonths == 12 || termMonths == 18 || termMonths == 24) ? termMonths : 12;
        if (coMakerId == null || coMakerId.trim().isEmpty() || activeMemberId.equals(coMakerId.trim())) {
            throw new IllegalArgumentException("Please select a fellow cooperative member as your Co-Maker.");
        }
        String cleanPurpose = purpose == null ? "" : purpose.trim();
        if (cleanPurpose.length() < 4) {
            throw new IllegalArgumentException("Please describe the loan purpose (at least 4 characters).");
        }
        String cleanType = (loanType == null || loanType.trim().isEmpty()) ? "Salary Loan" : loanType.trim();
        String loanNo = "LN-2026-0" + LOAN_SEQ.incrementAndGet();
        double monthly = calcMonthly(principal, term);

        LOANS.add(0, Java8.linkedMap(
            "id", loanNo,
            "borrowerId", activeMemberId,
            "borrowerName", memberName(activeMemberId),
            "loanType", cleanType,
            "principal", principal,
            "principalFmt", peso(principal),
            "balance", principal,
            "balanceFmt", peso(principal),
            "termMonths", term,
            "monthlyFmt", peso(monthly),
            "coMakerId", coMakerId.trim(),
            "coMakerName", memberName(coMakerId.trim()),
            "purpose", cleanPurpose,
            "status", "pending",
            "reviewedBy", "",
            "remarks", ""
        ));
        return memberLoans();
    }

    public static synchronized List<Map<String, Object>> reviewLoan(String loanId, String decision, String remarks) {
        Map<String, Object> actor = rawMember(activeMemberId);
        if (!Boolean.TRUE.equals(actor.get("isOfficer"))) {
            throw new IllegalStateException("Only cooperative officers (Elena, Marco, or David) can approve or decline loans.");
        }
        String cleanDec = "approved".equals(decision) ? "approved" : "declined";
        String cleanRemarks = (remarks == null || remarks.trim().isEmpty())
            ? ("approved".equals(cleanDec) ? "Verified CBU and co-maker backing." : "Declined after credit committee review.")
            : remarks.trim();

        for (Map<String, Object> ln : LOANS) {
            if (loanId != null && loanId.equals(ln.get("id"))) {
                ln.put("status", "approved".equals(cleanDec) ? "active" : "declined");
                ln.put("reviewedBy", actor.get("name"));
                ln.put("remarks", cleanRemarks);
                if ("approved".equals(cleanDec)) {
                    String bId = String.valueOf(ln.get("borrowerId"));
                    double amt = ((Number) ln.get("principal")).doubleValue();
                    Map<String, Object> borrower = rawMember(bId);
                    double newSav = ((Number) borrower.get("savings")).doubleValue() + amt;
                    borrower.put("savings", newSav);
                    LEDGER.add(0, Java8.linkedMap(
                        "id", "TX-" + TX_SEQ.incrementAndGet(),
                        "date", DATE_FMT.format(Instant.now()),
                        "memberId", bId,
                        "memberName", borrower.get("name"),
                        "account", "Loan Disbursement",
                        "type", "deposit",
                        "amount", amt,
                        "amountFmt", "+" + peso(amt),
                        "isCredit", true,
                        "balanceAfterFmt", peso(newSav),
                        "note", ln.get("id") + " (" + ln.get("loanType") + ") credited to savings"
                    ));
                }
                HISTORY.add(0, Java8.linkedMap(
                    "id", "HIS-" + REQ_SEQ.incrementAndGet(),
                    "itemRef", ln.get("id"),
                    "title", ln.get("loanType") + " (" + ln.get("borrowerName") + " · " + ln.get("principalFmt") + ")",
                    "decision", cleanDec,
                    "reviewer", actor.get("name"),
                    "remarks", cleanRemarks
                ));
                return pendingLoans();
            }
        }
        throw new IllegalArgumentException("Loan application not found: " + loanId);
    }

    public static synchronized List<Map<String, Object>> reviewRequest(String reqId, String decision, String remarks) {
        Map<String, Object> actor = rawMember(activeMemberId);
        if (!Boolean.TRUE.equals(actor.get("isOfficer"))) {
            throw new IllegalStateException("Only cooperative officers (Elena, Marco, or David) can review member requests.");
        }
        String cleanDec = "approved".equals(decision) ? "approved" : "declined";
        String cleanRemarks = (remarks == null || remarks.trim().isEmpty())
            ? ("approved".equals(cleanDec) ? "Approved by officer queue." : "Declined pending further documents.")
            : remarks.trim();

        for (Map<String, Object> req : REQUESTS) {
            if (reqId != null && reqId.equals(req.get("id"))) {
                req.put("status", cleanDec);
                req.put("reviewedBy", actor.get("name"));
                req.put("remarks", cleanRemarks);
                if ("approved".equals(cleanDec) && "CBU Subscription".equals(req.get("category"))) {
                    String mId = String.valueOf(req.get("memberId"));
                    double amt = ((Number) req.get("amount")).doubleValue();
                    Map<String, Object> target = rawMember(mId);
                    double nextCbu = ((Number) target.get("shareCapital")).doubleValue() + amt;
                    target.put("shareCapital", nextCbu);
                    LEDGER.add(0, Java8.linkedMap(
                        "id", "TX-" + TX_SEQ.incrementAndGet(),
                        "date", DATE_FMT.format(Instant.now()),
                        "memberId", mId,
                        "memberName", target.get("name"),
                        "account", "Share Capital (CBU)",
                        "type", "deposit",
                        "amount", amt,
                        "amountFmt", "+" + peso(amt),
                        "isCredit", true,
                        "balanceAfterFmt", peso(nextCbu),
                        "note", req.get("id") + " CBU subscription approved"
                    ));
                }
                HISTORY.add(0, Java8.linkedMap(
                    "id", "HIS-" + REQ_SEQ.incrementAndGet(),
                    "itemRef", req.get("id"),
                    "title", req.get("category") + " (" + req.get("applicantName") + ")",
                    "decision", cleanDec,
                    "reviewer", actor.get("name"),
                    "remarks", cleanRemarks
                ));
                return pendingRequests();
            }
        }
        throw new IllegalArgumentException("Request not found: " + reqId);
    }

    public static synchronized Map<String, Object> apiDashboard() {
        return Java8.linkedMap(
            "member", currentMember(),
            "pendingApprovals", pendingApprovalsCount(),
            "loans", memberLoans(),
            "recentLedger", memberLedger()
        );
    }
}
