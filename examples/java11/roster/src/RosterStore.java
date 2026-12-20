package dev.lyn.compiled;

import static dev.lyn.util.Java8.linkedMap;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Thread-safe in-memory store for ShiftGrid Hospital Roster (Java 11, zero external deps). */
public final class RosterStore {
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final List<String> DAY_KEYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    private static final List<String> DAY_LABELS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");

    private static final List<Map<String, Object>> DEPARTMENTS = new ArrayList<>();
    private static final List<Map<String, Object>> STAFF = new ArrayList<>();
    private static final List<Map<String, Object>> SHIFTS = new ArrayList<>();
    private static final List<Map<String, Object>> SWAPS = new ArrayList<>();
    private static final List<Map<String, Object>> TIME_OFF = new ArrayList<>();
    private static final AtomicInteger SHIFT_SEQ = new AtomicInteger(100);
    private static final AtomicInteger SWAP_SEQ = new AtomicInteger(200);
    private static final AtomicInteger OFF_SEQ = new AtomicInteger(300);

    private static String activePersonaId = "e1";

    static {
        reset();
    }

    private RosterStore() {}

    public static synchronized void reset() {
        List.of(DEPARTMENTS, STAFF, SHIFTS, SWAPS, TIME_OFF).forEach(List::clear);
        SHIFT_SEQ.set(100);
        SWAP_SEQ.set(200);
        OFF_SEQ.set(300);
        activePersonaId = "e1";

        DEPARTMENTS.addAll(List.of(
            linkedMap("code", "ER", "name", "Emergency Room", "color", "#dc2626", "minDaily", 2),
            linkedMap("code", "ICU", "name", "Intensive Care", "color", "#4f46e5", "minDaily", 2),
            linkedMap("code", "PEDS", "name", "Pediatrics", "color", "#059669", "minDaily", 1),
            linkedMap("code", "SURG", "name", "Surgery & OR", "color", "#d97706", "minDaily", 1)
        ));

        addStaff("e1", "Dr. Elena Reyes", "ER", "manager", "ER Operations Chief", 92, 40, "Trauma,ACLS,Triage");
        addStaff("e2", "Maya Santos, RN", "ER", "staff", "Senior ER Nurse", 54, 40, "ACLS,PALS,Triage");
        addStaff("e3", "Dr. Marcus Vance", "ICU", "lead", "ICU Charge Physician", 96, 40, "Ventilator,ECMO,ACLS");
        addStaff("e4", "Priya Nair, RN", "ICU", "staff", "Critical Care Nurse", 56, 40, "ICU,CRRT,ACLS");
        addStaff("e5", "Dr. Hannah Cho", "PEDS", "lead", "Pediatrics Attending", 88, 40, "PALS,NICU,Pediatrics");
        addStaff("e6", "Liam O'Connor, RN", "PEDS", "staff", "Pediatric Ward RN", 49, 40, "PALS,IV-Therapy,Family-Care");
        addStaff("e7", "Dr. David Okafor", "SURG", "lead", "Lead Surgical Specialist", 104, 40, "OR-Lead,Trauma,ATLS");
        addStaff("e8", "Sofia Alvarez, RN", "SURG", "staff", "Scrub & Recovery RN", 52, 40, "OR-Scrub,PACU,BLS");

        // ER shifts (Maya Santos gets 44h -> >40h overtime compliance badge right away!)
        addShift("e1", "ER", "mon", "07:00-15:00", 8, "day", "Trauma lead");
        addShift("e1", "ER", "tue", "07:00-15:00", 8, "day", "ED rounds");
        addShift("e1", "ER", "thu", "07:00-15:00", 8, "day", "Triage oversight");
        addShift("e1", "ER", "fri", "07:00-15:00", 8, "day", "Handover review");

        addShift("e2", "ER", "mon", "07:00-19:00", 12, "long", "Bay 1-4 triage");
        addShift("e2", "ER", "tue", "07:00-19:00", 12, "long", "Trauma bay");
        addShift("e2", "ER", "thu", "07:00-19:00", 12, "long", "Rapid assessment");
        addShift("e2", "ER", "sat", "15:00-23:00", 8, "evening", "Weekend coverage");

        // ICU shifts
        addShift("e3", "ICU", "mon", "07:00-15:00", 8, "day", "Ventilator rounds");
        addShift("e3", "ICU", "wed", "07:00-19:00", 12, "long", "ECMO unit lead");
        addShift("e3", "ICU", "fri", "07:00-19:00", 12, "long", "Critical consults");

        addShift("e4", "ICU", "tue", "23:00-07:00", 8, "night", "Night telemetry");
        addShift("e4", "ICU", "wed", "23:00-07:00", 8, "night", "CRRT monitoring");
        addShift("e4", "ICU", "fri", "15:00-23:00", 8, "evening", "Step-down care");
        addShift("e4", "ICU", "sun", "07:00-19:00", 12, "long", "Sunday ICU cover");

        // Pediatrics shifts
        addShift("e5", "PEDS", "mon", "07:00-15:00", 8, "day", "PICU rounds");
        addShift("e5", "PEDS", "wed", "07:00-15:00", 8, "day", "Clinic consults");
        addShift("e5", "PEDS", "thu", "07:00-15:00", 8, "day", "NICU handover");

        addShift("e6", "PEDS", "tue", "07:00-15:00", 8, "day", "Ward B");
        addShift("e6", "PEDS", "thu", "15:00-23:00", 8, "evening", "Evening admissions");
        addShift("e6", "PEDS", "sat", "07:00-15:00", 8, "day", "Weekend ward");

        // Surgery shifts
        addShift("e7", "SURG", "mon", "07:00-19:00", 12, "long", "OR Suite 1");
        addShift("e7", "SURG", "wed", "07:00-19:00", 12, "long", "OR Suite 2");
        addShift("e7", "SURG", "fri", "07:00-15:00", 8, "day", "Post-op consult");

        addShift("e8", "SURG", "tue", "07:00-15:00", 8, "day", "OR Scrub 1");
        addShift("e8", "SURG", "thu", "07:00-15:00", 8, "day", "PACU recovery");
        addShift("e8", "SURG", "sun", "07:00-15:00", 8, "day", "On-call trauma OR");

        // Open unassigned shifts across departments (ready to claim!)
        addShift("", "ER", "wed", "15:00-23:00", 8, "evening", "Open ER surge shift");
        addShift("", "ICU", "thu", "23:00-07:00", 8, "night", "Open ICU night coverage");
        addShift("", "PEDS", "fri", "07:00-15:00", 8, "day", "Open Pediatrics ward");
        addShift("", "SURG", "sat", "07:00-19:00", 12, "long", "Open Weekend OR suite");

        // Seed swap requests
        SWAPS.add(linkedMap(
            "id", "sw1", "shiftId", "sh108", "requesterId", "e2", "requesterName", "Maya Santos, RN",
            "targetId", "e1", "targetName", "Dr. Elena Reyes", "deptCode", "ER", "deptColor", "#dc2626",
            "dayLabel", "Sat 15:00-23:00 (8h)", "reason", "Approaching 44h weekly overtime cap; requesting weekend relief.",
            "status", "pending", "reviewedBy", ""
        ));
        SWAPS.add(linkedMap(
            "id", "sw2", "shiftId", "sh115", "requesterId", "e4", "requesterName", "Priya Nair, RN",
            "targetId", "e3", "targetName", "Dr. Marcus Vance", "deptCode", "ICU", "deptColor", "#4f46e5",
            "dayLabel", "Sun 07:00-19:00 (12h)", "reason", "Attending ACLS recertification workshop Sunday morning.",
            "status", "pending", "reviewedBy", ""
        ));
        SWAPS.add(linkedMap(
            "id", "sw3", "shiftId", "sh120", "requesterId", "e6", "requesterName", "Liam O'Connor, RN",
            "targetId", "e5", "targetName", "Dr. Hannah Cho", "deptCode", "PEDS", "deptColor", "#059669",
            "dayLabel", "Thu 15:00-23:00 (8h)", "reason", "Childcare schedule overlap on Thursday evening.",
            "status", "approved", "reviewedBy", "Dr. Elena Reyes"
        ));

        // Seed time-off requests
        TIME_OFF.add(linkedMap(
            "id", "to1", "employeeId", "e8", "employeeName", "Sofia Alvarez, RN", "deptCode", "SURG",
            "deptColor", "#d97706", "type", "PTO", "dates", "Next Mon - Tue (2 days)",
            "reason", "Family travel out of town.", "status", "pending", "reviewedBy", ""
        ));
        TIME_OFF.add(linkedMap(
            "id", "to2", "employeeId", "e6", "employeeName", "Liam O'Connor, RN", "deptCode", "PEDS",
            "deptColor", "#059669", "type", "CME", "dates", "Next Thu (1 day)",
            "reason", "Pediatric emergency nursing symposium.", "status", "pending", "reviewedBy", ""
        ));
        TIME_OFF.add(linkedMap(
            "id", "to3", "employeeId", "e4", "employeeName", "Priya Nair, RN", "deptCode", "ICU",
            "deptColor", "#4f46e5", "type", "Sick", "dates", "Last Fri (1 day)",
            "reason", "Dental procedure recovery.", "status", "approved", "reviewedBy", "Dr. Marcus Vance"
        ));
    }

    private static void addStaff(
        String id, String name, String deptCode, String role, String title,
        int hourlyRate, int maxHours, String skills
    ) {
        STAFF.add(linkedMap(
            "id", id,
            "name", name,
            "initials", computeInitials(name),
            "deptCode", deptCode,
            "deptName", deptName(deptCode),
            "deptColor", deptColor(deptCode),
            "role", role,
            "title", title,
            "hourlyRate", hourlyRate,
            "maxHours", maxHours,
            "skills", skills
        ));
    }

    private static void addShift(String empId, String deptCode, String dayKey, String timeRange, int hours, String shiftType, String notes) {
        SHIFTS.add(linkedMap(
            "id", "sh" + SHIFT_SEQ.incrementAndGet(),
            "employeeId", empId,
            "employeeName", empId.isEmpty() ? "Open Shift" : staffName(empId),
            "deptCode", deptCode,
            "deptColor", deptColor(deptCode),
            "dayKey", dayKey,
            "dayLabel", dayLabel(dayKey),
            "timeRange", timeRange,
            "hours", hours,
            "shiftType", shiftType,
            "notes", notes
        ));
    }

    private static String computeInitials(String name) {
        return Stream.of(name.replace("Dr. ", "").replace(", RN", "").split("\\s+"))
            .limit(2)
            .map(part -> part.substring(0, 1).toUpperCase(Locale.ROOT))
            .collect(Collectors.joining());
    }

    /** The first row whose key has this value. */
    private static Optional<Map<String, Object>> find(List<Map<String, Object>> rows, String key, String value) {
        return rows.stream().filter(row -> row.get(key).equals(value)).findFirst();
    }

    private static String text(Map<String, Object> row, String key) {
        return String.valueOf(row.get(key));
    }

    private static int number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).intValue();
    }

    private static String deptColor(String code) {
        return find(DEPARTMENTS, "code", code).map(d -> text(d, "color")).orElse("#4f46e5");
    }

    private static String deptName(String code) {
        return find(DEPARTMENTS, "code", code).map(d -> text(d, "name")).orElse(code);
    }

    private static String staffName(String id) {
        return find(STAFF, "id", id).map(st -> text(st, "name")).orElse("Unassigned");
    }

    private static String dayLabel(String key) {
        var day = DAY_KEYS.indexOf(key);
        return day < 0 ? "Sun" : DAY_LABELS.get(day);
    }

    public static synchronized String weekLabel() {
        var monday = LocalDate.now().with(DayOfWeek.MONDAY);
        return SHORT_DATE.format(monday) + " - " + SHORT_DATE.format(monday.plusDays(6)) + ", " + monday.getYear();
    }

    public static synchronized List<Map<String, Object>> days() {
        var today = LocalDate.now();
        var monday = today.with(DayOfWeek.MONDAY);
        return IntStream.range(0, 7).mapToObj(i -> {
            var date = monday.plusDays(i);
            return linkedMap(
                "key", DAY_KEYS.get(i),
                "dow", DAY_LABELS.get(i),
                "dateLabel", SHORT_DATE.format(date),
                "isToday", date.equals(today),
                "isWeekend", i >= 5
            );
        }).collect(Collectors.toList());
    }

    private static List<Map<String, Object>> copies(List<Map<String, Object>> rows) {
        return rows.stream().map(LinkedHashMap::new).collect(Collectors.toList());
    }

    public static synchronized List<Map<String, Object>> departments() {
        return copies(DEPARTMENTS);
    }

    public static synchronized List<Map<String, Object>> shifts() {
        return copies(SHIFTS);
    }

    public static synchronized List<Map<String, Object>> swaps() {
        return copies(SWAPS);
    }

    public static synchronized List<Map<String, Object>> timeOff() {
        return copies(TIME_OFF);
    }

    /** The staff with their hours of the week. */
    public static synchronized List<Map<String, Object>> employees() {
        return STAFF.stream().map(RosterStore::withWeek).collect(Collectors.toList());
    }

    private static Map<String, Object> withWeek(Map<String, Object> staff) {
        var hours = SHIFTS.stream()
            .filter(sh -> sh.get("employeeId").equals(staff.get("id")))
            .mapToInt(sh -> number(sh, "hours"))
            .summaryStatistics();
        var weekHours = (int) hours.getSum();
        var maxHours = number(staff, "maxHours");

        var out = new LinkedHashMap<>(staff);
        out.put("weekHours", weekHours);
        out.put("shiftCount", (int) hours.getCount());
        out.put("overtimeHours", Math.max(0, weekHours - maxHours));
        out.put("isOvertime", weekHours > 40);
        out.put("utilPct", maxHours > 0 ? Math.min(150, (int) Math.round(weekHours * 100.0 / maxHours)) : 0);
        return out;
    }

    public static synchronized int pendingRequestsCount() {
        return (int) Stream.of(SWAPS, TIME_OFF)
            .flatMap(List::stream)
            .filter(request -> "pending".equals(request.get("status")))
            .count();
    }

    private static Map<String, Object> asPersona(Map<String, Object> staff) {
        var out = new LinkedHashMap<>(staff);
        out.put("canManage", Set.of("manager", "lead").contains(text(staff, "role")));
        return out;
    }

    public static synchronized Map<String, Object> activePersona() {
        return asPersona(find(STAFF, "id", activePersonaId).orElseThrow());
    }

    public static synchronized List<Map<String, Object>> switcherPersonas() {
        return Stream.of("e1", "e3", "e2", "e4")
            .flatMap(id -> find(STAFF, "id", id).stream())
            .map(RosterStore::asPersona)
            .collect(Collectors.toList());
    }

    public static synchronized Map<String, Object> switchPersona(String empId) {
        if (find(STAFF, "id", empId).isEmpty()) {
            throw new IllegalArgumentException("Unknown staff persona: " + empId);
        }
        activePersonaId = empId;
        return activePersona();
    }

    /** The active persona, who must be a manager or a lead. */
    private static Map<String, Object> requireManager(String refusal) {
        var actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) throw new IllegalStateException(refusal);
        return actor;
    }

    private static Map<String, Object> requireShift(String shiftId) {
        return find(SHIFTS, "id", shiftId)
            .orElseThrow(() -> new IllegalArgumentException("Shift not found: " + shiftId));
    }

    /** Gives a shift to someone, or opens it when the id is empty. */
    private static void assign(Map<String, Object> shift, String empId) {
        shift.put("employeeId", empId);
        shift.put("employeeName", empId.isEmpty() ? "Open Shift" : staffName(empId));
    }

    public static synchronized List<Map<String, Object>> claimOpenShift(String shiftId) {
        var shift = requireShift(shiftId);
        if (!text(shift, "employeeId").isEmpty()) {
            throw new IllegalStateException("Shift is already assigned.");
        }
        assign(shift, activePersonaId);
        return shifts();
    }

    public static synchronized List<Map<String, Object>> addShift(
        String employeeId, String deptCode, String dayKey, String preset, String notes
    ) {
        requireManager("Only Managers or Charge Leads can schedule new shifts. Switch role in the sidebar.");
        var dept = blankTo(deptCode, "ER").toUpperCase(Locale.ROOT);
        var day = blankTo(dayKey, "mon").toLowerCase(Locale.ROOT);
        var empId = idOrOpen(employeeId);

        switch (Objects.requireNonNullElse(preset, "day")) {
            case "evening": addShift(empId, dept, day, "15:00-23:00", 8, "evening", orEmpty(notes)); break;
            case "night": addShift(empId, dept, day, "23:00-07:00", 8, "night", orEmpty(notes)); break;
            case "long": addShift(empId, dept, day, "07:00-19:00", 12, "long", orEmpty(notes)); break;
            default: addShift(empId, dept, day, "07:00-15:00", 8, "day", orEmpty(notes));
        }
        return shifts();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** The form sends OPEN for "nobody yet". */
    private static String idOrOpen(String empId) {
        return "OPEN".equals(empId) ? "" : orEmpty(empId);
    }

    public static synchronized List<Map<String, Object>> unassignShift(String shiftId) {
        requireManager("Only Managers or Charge Leads can unassign shifts.");
        assign(requireShift(shiftId), "");
        return shifts();
    }

    public static synchronized List<Map<String, Object>> deleteShift(String shiftId) {
        requireManager("Only Managers or Charge Leads can delete shifts.");
        SHIFTS.remove(requireShift(shiftId));
        return shifts();
    }

    public static synchronized List<Map<String, Object>> reviewSwap(String swapId, String decision) {
        var actor = requireManager("Only Managers or Charge Leads can review swap requests. Switch role in the sidebar.");
        var swap = find(SWAPS, "id", swapId)
            .orElseThrow(() -> new IllegalArgumentException("Swap request not found: " + swapId));
        if (review(swap, decision, actor)) {
            find(SHIFTS, "id", text(swap, "shiftId")).ifPresent(shift -> assign(shift, text(swap, "targetId")));
        }
        return swaps();
    }

    public static synchronized List<Map<String, Object>> reviewTimeOff(String reqId, String decision) {
        var actor = requireManager("Only Managers or Charge Leads can review time-off requests. Switch role in the sidebar.");
        var request = find(TIME_OFF, "id", reqId)
            .orElseThrow(() -> new IllegalArgumentException("Time-off request not found: " + reqId));
        review(request, decision, actor);
        return timeOff();
    }

    /** Writes the decision on a request; true when it is approved. */
    private static boolean review(Map<String, Object> request, String decision, Map<String, Object> actor) {
        var approved = "approved".equals(decision);
        request.put("status", approved ? "approved" : "rejected");
        request.put("reviewedBy", actor.get("name"));
        return approved;
    }

    public static synchronized List<Map<String, Object>> createSwap(String shiftId, String targetId, String reason) {
        var actor = activePersona();
        var cleanReason = orEmpty(reason);
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason (at least 3 characters).");
        }
        var shift = find(SHIFTS, "id", shiftId)
            .orElseThrow(() -> new IllegalArgumentException("Please select an assigned shift to swap."));
        var target = idOrOpen(targetId);
        SWAPS.add(0, linkedMap(
            "id", "sw" + SWAP_SEQ.incrementAndGet(),
            "shiftId", shift.get("id"),
            "requesterId", actor.get("id"),
            "requesterName", actor.get("name"),
            "targetId", target,
            "targetName", target.isEmpty() ? "Open Pool" : staffName(target),
            "deptCode", shift.get("deptCode"),
            "deptColor", shift.get("deptColor"),
            "dayLabel", shift.get("dayLabel") + " " + shift.get("timeRange") + " (" + shift.get("hours") + "h)",
            "reason", cleanReason,
            "status", "pending",
            "reviewedBy", ""
        ));
        return swaps();
    }

    public static synchronized List<Map<String, Object>> createTimeOff(String dates, String type, String reason) {
        var actor = activePersona();
        var cleanDates = orEmpty(dates);
        var cleanReason = orEmpty(reason);
        if (cleanDates.length() < 3) {
            throw new IllegalArgumentException("Please enter requested dates (e.g. Next Wed - Thu).");
        }
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason for your leave.");
        }
        TIME_OFF.add(0, linkedMap(
            "id", "to" + OFF_SEQ.incrementAndGet(),
            "employeeId", actor.get("id"),
            "employeeName", actor.get("name"),
            "deptCode", actor.get("deptCode"),
            "deptColor", actor.get("deptColor"),
            "type", type == null || type.isEmpty() ? "PTO" : type.trim(),
            "dates", cleanDates,
            "reason", cleanReason,
            "status", "pending",
            "reviewedBy", ""
        ));
        return timeOff();
    }

    public static synchronized Map<String, Object> apiSummary() {
        var open = (int) SHIFTS.stream().filter(sh -> text(sh, "employeeId").isEmpty()).count();
        return linkedMap(
            "weekLabel", weekLabel(),
            "assignedShifts", SHIFTS.size() - open,
            "openShifts", open,
            "totalHours", SHIFTS.stream().mapToInt(sh -> number(sh, "hours")).sum(),
            "overtimeStaff", (int) employees().stream().filter(emp -> Boolean.TRUE.equals(emp.get("isOvertime"))).count(),
            "pendingRequests", pendingRequestsCount(),
            "persona", activePersona()
        );
    }
}
