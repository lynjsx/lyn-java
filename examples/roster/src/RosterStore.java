package dev.lyn.compiled;

import dev.lyn.util.Java8;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory store for ShiftGrid Hospital Roster (Java 8+ compatible, zero external deps). */
public final class RosterStore {
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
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
        DEPARTMENTS.clear();
        STAFF.clear();
        SHIFTS.clear();
        SWAPS.clear();
        TIME_OFF.clear();
        SHIFT_SEQ.set(100);
        SWAP_SEQ.set(200);
        OFF_SEQ.set(300);
        activePersonaId = "e1";

        DEPARTMENTS.add(Java8.linkedMap("code", "ER", "name", "Emergency Room", "color", "#dc2626", "minDaily", 2));
        DEPARTMENTS.add(Java8.linkedMap("code", "ICU", "name", "Intensive Care", "color", "#4f46e5", "minDaily", 2));
        DEPARTMENTS.add(Java8.linkedMap("code", "PEDS", "name", "Pediatrics", "color", "#059669", "minDaily", 1));
        DEPARTMENTS.add(Java8.linkedMap("code", "SURG", "name", "Surgery & OR", "color", "#d97706", "minDaily", 1));

        addStaff("e1", "Dr. Elena Reyes", "ER", "manager", "ER Operations Chief", 92, 40, "Trauma,ACLS,Triage");
        addStaff("e2", "Maya Santos, RN", "ER", "staff", "Senior ER Nurse", 54, 40, "ACLS,PALS,Triage");
        addStaff("e3", "Dr. Marcus Vance", "ICU", "lead", "ICU Charge Physician", 96, 40, "Ventilator,ECMO,ACLS");
        addStaff("e4", "Priya Nair, RN", "ICU", "staff", "Critical Care Nurse", 56, 40, "ICU,CRRT,ACLS");
        addStaff("e5", "Dr. Hannah Cho", "PEDS", "lead", "Pediatrics Attending", 88, 40, "PALS,NICU,Pediatrics");
        addStaff("e6", "Liam O'Connor, RN", "PEDS", "staff", "Pediatric Ward RN", 49, 40, "PALS,IV-Therapy,Family-Care");
        addStaff("e7", "Dr. David Okafor", "SURG", "lead", "Lead Surgical Specialist", 104, 40, "OR-Lead,Trauma,ATLS");
        addStaff("e8", "Sofia Alvarez, RN", "SURG", "staff", "Scrub & Recovery RN", 52, 40, "OR-Scrub,PACU,BLS");

        // ER shifts (Maya Santos gets 44h -> >40h overtime compliance badge right away!)
        seedShift("e1", "ER", "mon", "07:00-15:00", 8, "day", "Trauma lead");
        seedShift("e1", "ER", "tue", "07:00-15:00", 8, "day", "ED rounds");
        seedShift("e1", "ER", "thu", "07:00-15:00", 8, "day", "Triage oversight");
        seedShift("e1", "ER", "fri", "07:00-15:00", 8, "day", "Handover review");

        seedShift("e2", "ER", "mon", "07:00-19:00", 12, "long", "Bay 1-4 triage");
        seedShift("e2", "ER", "tue", "07:00-19:00", 12, "long", "Trauma bay");
        seedShift("e2", "ER", "thu", "07:00-19:00", 12, "long", "Rapid assessment");
        seedShift("e2", "ER", "sat", "15:00-23:00", 8, "evening", "Weekend coverage");

        // ICU shifts
        seedShift("e3", "ICU", "mon", "07:00-15:00", 8, "day", "Ventilator rounds");
        seedShift("e3", "ICU", "wed", "07:00-19:00", 12, "long", "ECMO unit lead");
        seedShift("e3", "ICU", "fri", "07:00-19:00", 12, "long", "Critical consults");

        seedShift("e4", "ICU", "tue", "23:00-07:00", 8, "night", "Night telemetry");
        seedShift("e4", "ICU", "wed", "23:00-07:00", 8, "night", "CRRT monitoring");
        seedShift("e4", "ICU", "fri", "15:00-23:00", 8, "evening", "Step-down care");
        seedShift("e4", "ICU", "sun", "07:00-19:00", 12, "long", "Sunday ICU cover");

        // Pediatrics shifts
        seedShift("e5", "PEDS", "mon", "07:00-15:00", 8, "day", "PICU rounds");
        seedShift("e5", "PEDS", "wed", "07:00-15:00", 8, "day", "Clinic consults");
        seedShift("e5", "PEDS", "thu", "07:00-15:00", 8, "day", "NICU handover");

        seedShift("e6", "PEDS", "tue", "07:00-15:00", 8, "day", "Ward B");
        seedShift("e6", "PEDS", "thu", "15:00-23:00", 8, "evening", "Evening admissions");
        seedShift("e6", "PEDS", "sat", "07:00-15:00", 8, "day", "Weekend ward");

        // Surgery shifts
        seedShift("e7", "SURG", "mon", "07:00-19:00", 12, "long", "OR Suite 1");
        seedShift("e7", "SURG", "wed", "07:00-19:00", 12, "long", "OR Suite 2");
        seedShift("e7", "SURG", "fri", "07:00-15:00", 8, "day", "Post-op consult");

        seedShift("e8", "SURG", "tue", "07:00-15:00", 8, "day", "OR Scrub 1");
        seedShift("e8", "SURG", "thu", "07:00-15:00", 8, "day", "PACU recovery");
        seedShift("e8", "SURG", "sun", "07:00-15:00", 8, "day", "On-call trauma OR");

        // Open unassigned shifts across departments (ready to claim!)
        seedShift("", "ER", "wed", "15:00-23:00", 8, "evening", "Open ER surge shift");
        seedShift("", "ICU", "thu", "23:00-07:00", 8, "night", "Open ICU night coverage");
        seedShift("", "PEDS", "fri", "07:00-15:00", 8, "day", "Open Pediatrics ward");
        seedShift("", "SURG", "sat", "07:00-19:00", 12, "long", "Open Weekend OR suite");

        // Seed swap requests
        SWAPS.add(Java8.linkedMap(
            "id", "sw1", "shiftId", "sh108", "requesterId", "e2", "requesterName", "Maya Santos, RN",
            "targetId", "e1", "targetName", "Dr. Elena Reyes", "deptCode", "ER", "deptColor", "#dc2626",
            "dayLabel", "Sat 15:00-23:00 (8h)", "reason", "Approaching 44h weekly overtime cap; requesting weekend relief.",
            "status", "pending", "reviewedBy", ""
        ));
        SWAPS.add(Java8.linkedMap(
            "id", "sw2", "shiftId", "sh115", "requesterId", "e4", "requesterName", "Priya Nair, RN",
            "targetId", "e3", "targetName", "Dr. Marcus Vance", "deptCode", "ICU", "deptColor", "#4f46e5",
            "dayLabel", "Sun 07:00-19:00 (12h)", "reason", "Attending ACLS recertification workshop Sunday morning.",
            "status", "pending", "reviewedBy", ""
        ));
        SWAPS.add(Java8.linkedMap(
            "id", "sw3", "shiftId", "sh120", "requesterId", "e6", "requesterName", "Liam O'Connor, RN",
            "targetId", "e5", "targetName", "Dr. Hannah Cho", "deptCode", "PEDS", "deptColor", "#059669",
            "dayLabel", "Thu 15:00-23:00 (8h)", "reason", "Childcare schedule overlap on Thursday evening.",
            "status", "approved", "reviewedBy", "Dr. Elena Reyes"
        ));

        // Seed time-off requests
        TIME_OFF.add(Java8.linkedMap(
            "id", "to1", "employeeId", "e8", "employeeName", "Sofia Alvarez, RN", "deptCode", "SURG",
            "deptColor", "#d97706", "type", "PTO", "dates", "Next Mon - Tue (2 days)",
            "reason", "Family travel out of town.", "status", "pending", "reviewedBy", ""
        ));
        TIME_OFF.add(Java8.linkedMap(
            "id", "to2", "employeeId", "e6", "employeeName", "Liam O'Connor, RN", "deptCode", "PEDS",
            "deptColor", "#059669", "type", "CME", "dates", "Next Thu (1 day)",
            "reason", "Pediatric emergency nursing symposium.", "status", "pending", "reviewedBy", ""
        ));
        TIME_OFF.add(Java8.linkedMap(
            "id", "to3", "employeeId", "e4", "employeeName", "Priya Nair, RN", "deptCode", "ICU",
            "deptColor", "#4f46e5", "type", "Sick", "dates", "Last Fri (1 day)",
            "reason", "Dental procedure recovery.", "status", "approved", "reviewedBy", "Dr. Marcus Vance"
        ));
    }

    private static void addStaff(
        String id, String name, String deptCode, String role, String title,
        int hourlyRate, int maxHours, String skills
    ) {
        String initials = computeInitials(name);
        STAFF.add(Java8.linkedMap(
            "id", id,
            "name", name,
            "initials", initials,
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

    private static void seedShift(String empId, String deptCode, String dayKey, String timeRange, int hours, String shiftType, String notes) {
        String id = "sh" + SHIFT_SEQ.incrementAndGet();
        SHIFTS.add(Java8.linkedMap(
            "id", id,
            "employeeId", empId == null ? "" : empId,
            "employeeName", empId == null || empId.isEmpty() ? "Open Shift" : staffName(empId),
            "deptCode", deptCode,
            "deptColor", deptColor(deptCode),
            "dayKey", dayKey,
            "dayLabel", dayLabel(dayKey),
            "timeRange", timeRange,
            "hours", hours,
            "shiftType", shiftType,
            "notes", notes == null ? "" : notes
        ));
    }

    private static String computeInitials(String name) {
        String cleaned = name.replace("Dr. ", "").replace(", RN", "").trim();
        String[] parts = cleaned.split("\\s+");
        if (parts.length >= 2) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase(Locale.ROOT);
        }
        return cleaned.length() >= 2 ? cleaned.substring(0, 2).toUpperCase(Locale.ROOT) : cleaned.toUpperCase(Locale.ROOT);
    }

    private static String deptColor(String code) {
        for (Map<String, Object> d : DEPARTMENTS) {
            if (code.equals(d.get("code"))) return String.valueOf(d.get("color"));
        }
        return "#4f46e5";
    }

    private static String deptName(String code) {
        for (Map<String, Object> d : DEPARTMENTS) {
            if (code.equals(d.get("code"))) return String.valueOf(d.get("name"));
        }
        return code;
    }

    private static String staffName(String id) {
        for (Map<String, Object> st : STAFF) {
            if (id.equals(st.get("id"))) return String.valueOf(st.get("name"));
        }
        return "Unassigned";
    }

    private static String dayLabel(String key) {
        if ("mon".equals(key)) return "Mon";
        if ("tue".equals(key)) return "Tue";
        if ("wed".equals(key)) return "Wed";
        if ("thu".equals(key)) return "Thu";
        if ("fri".equals(key)) return "Fri";
        if ("sat".equals(key)) return "Sat";
        return "Sun";
    }

    public static synchronized String weekLabel() {
        LocalDate monday = LocalDate.now().with(DayOfWeek.MONDAY);
        LocalDate sunday = monday.plusDays(6);
        return SHORT_DATE.format(monday) + " - " + SHORT_DATE.format(sunday) + ", " + monday.getYear();
    }

    public static synchronized List<Map<String, Object>> days() {
        LocalDate today = LocalDate.now();
        LocalDate monday = today.with(DayOfWeek.MONDAY);
        String[] keys = new String[] { "mon", "tue", "wed", "thu", "fri", "sat", "sun" };
        String[] dows = new String[] { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" };
        List<Map<String, Object>> out = new ArrayList<>(7);
        for (int i = 0; i < 7; i++) {
            LocalDate d = monday.plusDays(i);
            out.add(Java8.linkedMap(
                "key", keys[i],
                "dow", dows[i],
                "dateLabel", SHORT_DATE.format(d),
                "isToday", d.equals(today),
                "isWeekend", i >= 5
            ));
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> departments() {
        List<Map<String, Object>> out = new ArrayList<>(DEPARTMENTS.size());
        for (Map<String, Object> d : DEPARTMENTS) out.add(new LinkedHashMap<>(d));
        return out;
    }

    public static synchronized List<Map<String, Object>> employees() {
        List<Map<String, Object>> out = new ArrayList<>(STAFF.size());
        for (Map<String, Object> st : STAFF) {
            Map<String, Object> copy = new LinkedHashMap<>(st);
            String id = String.valueOf(st.get("id"));
            int hrs = 0;
            int shiftCount = 0;
            for (Map<String, Object> sh : SHIFTS) {
                if (id.equals(sh.get("employeeId"))) {
                    hrs += ((Number) sh.get("hours")).intValue();
                    shiftCount++;
                }
            }
            int maxH = ((Number) st.get("maxHours")).intValue();
            int ot = Math.max(0, hrs - maxH);
            int pct = maxH > 0 ? Math.min(150, (int) Math.round((hrs * 100.0) / maxH)) : 0;
            copy.put("weekHours", hrs);
            copy.put("shiftCount", shiftCount);
            copy.put("overtimeHours", ot);
            copy.put("isOvertime", hrs > 40);
            copy.put("utilPct", pct);
            out.add(copy);
        }
        return out;
    }

    public static synchronized List<Map<String, Object>> shifts() {
        List<Map<String, Object>> out = new ArrayList<>(SHIFTS.size());
        for (Map<String, Object> sh : SHIFTS) out.add(new LinkedHashMap<>(sh));
        return out;
    }

    public static synchronized List<Map<String, Object>> swaps() {
        List<Map<String, Object>> out = new ArrayList<>(SWAPS.size());
        for (Map<String, Object> sw : SWAPS) out.add(new LinkedHashMap<>(sw));
        return out;
    }

    public static synchronized List<Map<String, Object>> timeOff() {
        List<Map<String, Object>> out = new ArrayList<>(TIME_OFF.size());
        for (Map<String, Object> to : TIME_OFF) out.add(new LinkedHashMap<>(to));
        return out;
    }

    public static synchronized int pendingRequestsCount() {
        int n = 0;
        for (Map<String, Object> sw : SWAPS) if ("pending".equals(sw.get("status"))) n++;
        for (Map<String, Object> to : TIME_OFF) if ("pending".equals(to.get("status"))) n++;
        return n;
    }

    public static synchronized Map<String, Object> activePersona() {
        for (Map<String, Object> st : STAFF) {
            if (activePersonaId.equals(st.get("id"))) {
                Map<String, Object> copy = new LinkedHashMap<>(st);
                String role = String.valueOf(st.get("role"));
                copy.put("canManage", "manager".equals(role) || "lead".equals(role));
                return copy;
            }
        }
        Map<String, Object> first = new LinkedHashMap<>(STAFF.get(0));
        first.put("canManage", true);
        return first;
    }

    public static synchronized List<Map<String, Object>> switcherPersonas() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : Java8.listOf("e1", "e3", "e2", "e4")) {
            for (Map<String, Object> st : STAFF) {
                if (id.equals(st.get("id"))) {
                    Map<String, Object> copy = new LinkedHashMap<>(st);
                    String role = String.valueOf(st.get("role"));
                    copy.put("canManage", "manager".equals(role) || "lead".equals(role));
                    out.add(copy);
                }
            }
        }
        return out;
    }

    public static synchronized Map<String, Object> switchPersona(String empId) {
        for (Map<String, Object> st : STAFF) {
            if (empId != null && empId.equals(st.get("id"))) {
                activePersonaId = empId;
                return activePersona();
            }
        }
        throw new IllegalArgumentException("Unknown staff persona: " + empId);
    }

    public static synchronized List<Map<String, Object>> claimOpenShift(String shiftId) {
        Map<String, Object> actor = activePersona();
        String actorId = String.valueOf(actor.get("id"));
        String actorName = String.valueOf(actor.get("name"));
        for (Map<String, Object> sh : SHIFTS) {
            if (shiftId != null && shiftId.equals(sh.get("id"))) {
                if (!"".equals(sh.get("employeeId"))) {
                    throw new IllegalStateException("Shift is already assigned.");
                }
                sh.put("employeeId", actorId);
                sh.put("employeeName", actorName);
                return shifts();
            }
        }
        throw new IllegalArgumentException("Shift not found: " + shiftId);
    }

    public static synchronized List<Map<String, Object>> addShift(
        String employeeId, String deptCode, String dayKey, String preset, String notes
    ) {
        Map<String, Object> actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) {
            throw new IllegalStateException("Only Managers or Charge Leads can schedule new shifts. Switch role in the sidebar.");
        }
        String cleanDept = (deptCode == null || deptCode.trim().isEmpty()) ? "ER" : deptCode.trim().toUpperCase(Locale.ROOT);
        String cleanDay = (dayKey == null || dayKey.trim().isEmpty()) ? "mon" : dayKey.trim().toLowerCase(Locale.ROOT);
        String cleanEmp = (employeeId == null || "OPEN".equals(employeeId)) ? "" : employeeId.trim();

        String timeRange = "07:00-15:00";
        int hours = 8;
        String shiftType = "day";
        if ("evening".equals(preset)) {
            timeRange = "15:00-23:00";
            hours = 8;
            shiftType = "evening";
        } else if ("night".equals(preset)) {
            timeRange = "23:00-07:00";
            hours = 8;
            shiftType = "night";
        } else if ("long".equals(preset)) {
            timeRange = "07:00-19:00";
            hours = 12;
            shiftType = "long";
        }

        String id = "sh" + SHIFT_SEQ.incrementAndGet();
        SHIFTS.add(Java8.linkedMap(
            "id", id,
            "employeeId", cleanEmp,
            "employeeName", cleanEmp.isEmpty() ? "Open Shift" : staffName(cleanEmp),
            "deptCode", cleanDept,
            "deptColor", deptColor(cleanDept),
            "dayKey", cleanDay,
            "dayLabel", dayLabel(cleanDay),
            "timeRange", timeRange,
            "hours", hours,
            "shiftType", shiftType,
            "notes", notes == null ? "" : notes.trim()
        ));
        return shifts();
    }

    public static synchronized List<Map<String, Object>> unassignShift(String shiftId) {
        Map<String, Object> actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) {
            throw new IllegalStateException("Only Managers or Charge Leads can unassign shifts.");
        }
        for (Map<String, Object> sh : SHIFTS) {
            if (shiftId != null && shiftId.equals(sh.get("id"))) {
                sh.put("employeeId", "");
                sh.put("employeeName", "Open Shift");
                return shifts();
            }
        }
        throw new IllegalArgumentException("Shift not found: " + shiftId);
    }

    public static synchronized List<Map<String, Object>> deleteShift(String shiftId) {
        Map<String, Object> actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) {
            throw new IllegalStateException("Only Managers or Charge Leads can delete shifts.");
        }
        Iterator<Map<String, Object>> it = SHIFTS.iterator();
        while (it.hasNext()) {
            Object id = it.next().get("id"); // next() on every turn, or a null shiftId would loop forever
            if (shiftId != null && shiftId.equals(id)) {
                it.remove();
                return shifts();
            }
        }
        throw new IllegalArgumentException("Shift not found: " + shiftId);
    }

    public static synchronized List<Map<String, Object>> reviewSwap(String swapId, String decision) {
        Map<String, Object> actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) {
            throw new IllegalStateException("Only Managers or Charge Leads can review swap requests. Switch role in the sidebar.");
        }
        String cleanDec = "approved".equals(decision) ? "approved" : "rejected";
        for (Map<String, Object> sw : SWAPS) {
            if (swapId != null && swapId.equals(sw.get("id"))) {
                sw.put("status", cleanDec);
                sw.put("reviewedBy", actor.get("name"));
                if ("approved".equals(cleanDec)) {
                    String shId = String.valueOf(sw.get("shiftId"));
                    String targetId = String.valueOf(sw.get("targetId"));
                    for (Map<String, Object> sh : SHIFTS) {
                        if (shId.equals(sh.get("id"))) {
                            sh.put("employeeId", targetId);
                            sh.put("employeeName", targetId.isEmpty() ? "Open Shift" : staffName(targetId));
                            break;
                        }
                    }
                }
                return swaps();
            }
        }
        throw new IllegalArgumentException("Swap request not found: " + swapId);
    }

    public static synchronized List<Map<String, Object>> reviewTimeOff(String reqId, String decision) {
        Map<String, Object> actor = activePersona();
        if (!Boolean.TRUE.equals(actor.get("canManage"))) {
            throw new IllegalStateException("Only Managers or Charge Leads can review time-off requests. Switch role in the sidebar.");
        }
        String cleanDec = "approved".equals(decision) ? "approved" : "rejected";
        for (Map<String, Object> to : TIME_OFF) {
            if (reqId != null && reqId.equals(to.get("id"))) {
                to.put("status", cleanDec);
                to.put("reviewedBy", actor.get("name"));
                return timeOff();
            }
        }
        throw new IllegalArgumentException("Time-off request not found: " + reqId);
    }

    public static synchronized List<Map<String, Object>> createSwap(String shiftId, String targetId, String reason) {
        Map<String, Object> actor = activePersona();
        String cleanReason = reason == null ? "" : reason.trim();
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason (at least 3 characters).");
        }
        Map<String, Object> chosen = null;
        for (Map<String, Object> sh : SHIFTS) {
            if (shiftId != null && shiftId.equals(sh.get("id"))) {
                chosen = sh;
                break;
            }
        }
        if (chosen == null) {
            throw new IllegalArgumentException("Please select an assigned shift to swap.");
        }
        String cleanTarget = (targetId == null || "OPEN".equals(targetId)) ? "" : targetId.trim();
        String id = "sw" + SWAP_SEQ.incrementAndGet();
        SWAPS.add(0, Java8.linkedMap(
            "id", id,
            "shiftId", chosen.get("id"),
            "requesterId", actor.get("id"),
            "requesterName", actor.get("name"),
            "targetId", cleanTarget,
            "targetName", cleanTarget.isEmpty() ? "Open Pool" : staffName(cleanTarget),
            "deptCode", chosen.get("deptCode"),
            "deptColor", chosen.get("deptColor"),
            "dayLabel", chosen.get("dayLabel") + " " + chosen.get("timeRange") + " (" + chosen.get("hours") + "h)",
            "reason", cleanReason,
            "status", "pending",
            "reviewedBy", ""
        ));
        return swaps();
    }

    public static synchronized List<Map<String, Object>> createTimeOff(String dates, String type, String reason) {
        Map<String, Object> actor = activePersona();
        String cleanDates = dates == null ? "" : dates.trim();
        String cleanReason = reason == null ? "" : reason.trim();
        if (cleanDates.length() < 3) {
            throw new IllegalArgumentException("Please enter requested dates (e.g. Next Wed - Thu).");
        }
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason for your leave.");
        }
        String id = "to" + OFF_SEQ.incrementAndGet();
        TIME_OFF.add(0, Java8.linkedMap(
            "id", id,
            "employeeId", actor.get("id"),
            "employeeName", actor.get("name"),
            "deptCode", actor.get("deptCode"),
            "deptColor", actor.get("deptColor"),
            "type", (type == null || type.isEmpty()) ? "PTO" : type.trim(),
            "dates", cleanDates,
            "reason", cleanReason,
            "status", "pending",
            "reviewedBy", ""
        ));
        return timeOff();
    }

    public static synchronized Map<String, Object> apiSummary() {
        int open = 0;
        int assigned = 0;
        int totalHours = 0;
        for (Map<String, Object> sh : SHIFTS) {
            totalHours += ((Number) sh.get("hours")).intValue();
            if ("".equals(sh.get("employeeId"))) open++;
            else assigned++;
        }
        int otCount = 0;
        for (Map<String, Object> emp : employees()) {
            if (Boolean.TRUE.equals(emp.get("isOvertime"))) otCount++;
        }
        return Java8.linkedMap(
            "weekLabel", weekLabel(),
            "assignedShifts", assigned,
            "openShifts", open,
            "totalHours", totalHours,
            "overtimeStaff", otCount,
            "pendingRequests", pendingRequestsCount(),
            "persona", activePersona()
        );
    }
}
