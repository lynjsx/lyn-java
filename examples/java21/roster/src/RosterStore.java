package dev.lyn.compiled;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Thread-safe in-memory store for ShiftGrid Hospital Roster (Java 21, zero external deps). */
public final class RosterStore {
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final List<String> DAY_KEYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    private static final List<String> DAY_LABELS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");

    /** Who works when: employee (- for an open shift), department, day, type of shift, notes. Maya has more than 40 hours. */
    private static final String WEEK = """
        e1  ER    mon  day      Trauma lead
        e1  ER    tue  day      ED rounds
        e1  ER    thu  day      Triage oversight
        e1  ER    fri  day      Handover review
        e2  ER    mon  long     Bay 1-4 triage
        e2  ER    tue  long     Trauma bay
        e2  ER    thu  long     Rapid assessment
        e2  ER    sat  evening  Weekend coverage

        e3  ICU   mon  day      Ventilator rounds
        e3  ICU   wed  long     ECMO unit lead
        e3  ICU   fri  long     Critical consults
        e4  ICU   tue  night    Night telemetry
        e4  ICU   wed  night    CRRT monitoring
        e4  ICU   fri  evening  Step-down care
        e4  ICU   sun  long     Sunday ICU cover

        e5  PEDS  mon  day      PICU rounds
        e5  PEDS  wed  day      Clinic consults
        e5  PEDS  thu  day      NICU handover
        e6  PEDS  tue  day      Ward B
        e6  PEDS  thu  evening  Evening admissions
        e6  PEDS  sat  day      Weekend ward

        e7  SURG  mon  long     OR Suite 1
        e7  SURG  wed  long     OR Suite 2
        e7  SURG  fri  day      Post-op consult
        e8  SURG  tue  day      OR Scrub 1
        e8  SURG  thu  day      PACU recovery
        e8  SURG  sun  day      On-call trauma OR

        -   ER    wed  evening  Open ER surge shift
        -   ICU   thu  night    Open ICU night coverage
        -   PEDS  fri  day      Open Pediatrics ward
        -   SURG  sat  long     Open Weekend OR suite
        """;

    private static final List<Department> DEPARTMENTS = List.of(
        new Department("ER", "Emergency Room", "#dc2626", 2),
        new Department("ICU", "Intensive Care", "#4f46e5", 2),
        new Department("PEDS", "Pediatrics", "#059669", 1),
        new Department("SURG", "Surgery & OR", "#d97706", 1)
    );
    private static final List<Staff> STAFF = List.of(
        Staff.of("e1", "Dr. Elena Reyes", department("ER"), "manager", "ER Operations Chief", 92, 40, "Trauma,ACLS,Triage"),
        Staff.of("e2", "Maya Santos, RN", department("ER"), "staff", "Senior ER Nurse", 54, 40, "ACLS,PALS,Triage"),
        Staff.of("e3", "Dr. Marcus Vance", department("ICU"), "lead", "ICU Charge Physician", 96, 40, "Ventilator,ECMO,ACLS"),
        Staff.of("e4", "Priya Nair, RN", department("ICU"), "staff", "Critical Care Nurse", 56, 40, "ICU,CRRT,ACLS"),
        Staff.of("e5", "Dr. Hannah Cho", department("PEDS"), "lead", "Pediatrics Attending", 88, 40, "PALS,NICU,Pediatrics"),
        Staff.of("e6", "Liam O'Connor, RN", department("PEDS"), "staff", "Pediatric Ward RN", 49, 40, "PALS,IV-Therapy,Family-Care"),
        Staff.of("e7", "Dr. David Okafor", department("SURG"), "lead", "Lead Surgical Specialist", 104, 40, "OR-Lead,Trauma,ATLS"),
        Staff.of("e8", "Sofia Alvarez, RN", department("SURG"), "staff", "Scrub & Recovery RN", 52, 40, "OR-Scrub,PACU,BLS")
    );

    private static final List<Shift> SHIFTS = new ArrayList<>();
    private static final List<SwapRequest> SWAPS = new ArrayList<>();
    private static final List<TimeOffRequest> TIME_OFF = new ArrayList<>();
    private static final AtomicInteger SHIFT_SEQ = new AtomicInteger(100);
    private static final AtomicInteger SWAP_SEQ = new AtomicInteger(200);
    private static final AtomicInteger OFF_SEQ = new AtomicInteger(300);

    private static String activePersonaId = "e1";

    static {
        reset();
    }

    private RosterStore() {}

    public static synchronized void reset() {
        SHIFT_SEQ.set(100);
        SWAP_SEQ.set(200);
        OFF_SEQ.set(300);
        activePersonaId = "e1";

        SHIFTS.clear();
        WEEK.lines().filter(Predicate.not(String::isBlank)).forEach(line -> {
            var cells = line.split("\\s+", 5);
            add(cells[0].equals("-") ? "" : cells[0], cells[1], cells[2], cells[3], cells[4]);
        });

        SWAPS.clear();
        SWAPS.addAll(List.of(
            new SwapRequest(
                "sw1", "sh108", "e2", "Maya Santos, RN", "e1", "Dr. Elena Reyes", "ER", "#dc2626",
                "Sat 15:00-23:00 (8h)", "Approaching 44h weekly overtime cap; requesting weekend relief.", "pending", ""
            ),
            new SwapRequest(
                "sw2", "sh115", "e4", "Priya Nair, RN", "e3", "Dr. Marcus Vance", "ICU", "#4f46e5",
                "Sun 07:00-19:00 (12h)", "Attending ACLS recertification workshop Sunday morning.", "pending", ""
            ),
            new SwapRequest(
                "sw3", "sh120", "e6", "Liam O'Connor, RN", "e5", "Dr. Hannah Cho", "PEDS", "#059669",
                "Thu 15:00-23:00 (8h)", "Childcare schedule overlap on Thursday evening.", "approved", "Dr. Elena Reyes"
            )
        ));

        TIME_OFF.clear();
        TIME_OFF.addAll(List.of(
            new TimeOffRequest(
                "to1", "e8", "Sofia Alvarez, RN", "SURG", "#d97706", "PTO", "Next Mon - Tue (2 days)",
                "Family travel out of town.", "pending", ""
            ),
            new TimeOffRequest(
                "to2", "e6", "Liam O'Connor, RN", "PEDS", "#059669", "CME", "Next Thu (1 day)",
                "Pediatric emergency nursing symposium.", "pending", ""
            ),
            new TimeOffRequest(
                "to3", "e4", "Priya Nair, RN", "ICU", "#4f46e5", "Sick", "Last Fri (1 day)",
                "Dental procedure recovery.", "approved", "Dr. Marcus Vance"
            )
        ));
    }

    private static void add(String empId, String deptCode, String dayKey, String shiftType, String notes) {
        var time = ShiftTime.of(shiftType);
        SHIFTS.add(new Shift(
            "sh" + SHIFT_SEQ.incrementAndGet(), empId, holderName(empId), deptCode, deptColor(deptCode),
            dayKey, dayLabel(dayKey), time.range(), time.hours(), time.type(), notes
        ));
    }

    private static Department department(String code) {
        return DEPARTMENTS.stream().filter(d -> d.code().equals(code)).findFirst().orElseThrow();
    }

    private static String deptColor(String code) {
        return DEPARTMENTS.stream().filter(d -> d.code().equals(code)).map(Department::color).findFirst().orElse("#4f46e5");
    }

    private static Optional<Staff> findStaff(String id) {
        return STAFF.stream().filter(st -> st.id().equals(id)).findFirst();
    }

    private static Optional<Shift> findShift(String id) {
        return SHIFTS.stream().filter(sh -> sh.id().equals(id)).findFirst();
    }

    private static String staffName(String id) {
        return findStaff(id).map(Staff::name).orElse("Unassigned");
    }

    /** The name on a shift: nobody has it when the id is empty. */
    private static String holderName(String empId) {
        return empId.isEmpty() ? "Open Shift" : staffName(empId);
    }

    private static String dayLabel(String key) {
        var day = DAY_KEYS.indexOf(key);
        return day < 0 ? "Sun" : DAY_LABELS.get(day);
    }

    public static synchronized String weekLabel() {
        var monday = LocalDate.now().with(DayOfWeek.MONDAY);
        return SHORT_DATE.format(monday) + " - " + SHORT_DATE.format(monday.plusDays(6)) + ", " + monday.getYear();
    }

    public static synchronized List<Day> days() {
        var today = LocalDate.now();
        var monday = today.with(DayOfWeek.MONDAY);
        return IntStream.range(0, 7).mapToObj(i -> {
            var date = monday.plusDays(i);
            return new Day(DAY_KEYS.get(i), DAY_LABELS.get(i), SHORT_DATE.format(date), date.equals(today), i >= 5);
        }).toList();
    }

    public static synchronized List<Department> departments() {
        return DEPARTMENTS;
    }

    public static synchronized List<Shift> shifts() {
        return List.copyOf(SHIFTS);
    }

    public static synchronized List<SwapRequest> swaps() {
        return List.copyOf(SWAPS);
    }

    public static synchronized List<TimeOffRequest> timeOff() {
        return List.copyOf(TIME_OFF);
    }

    /** The staff with their hours of the week. */
    public static synchronized List<StaffWeek> employees() {
        var shifts = SHIFTS.stream().collect(Collectors.groupingBy(Shift::employeeId));
        return STAFF.stream().map(st -> StaffWeek.of(st, shifts.getOrDefault(st.id(), List.of()))).toList();
    }

    public static synchronized int pendingRequestsCount() {
        return (int) Stream.<StaffRequest>concat(SWAPS.stream(), TIME_OFF.stream()).filter(StaffRequest::isPending).count();
    }

    private static Staff actor() {
        return findStaff(activePersonaId).orElseThrow();
    }

    public static synchronized Persona activePersona() {
        return Persona.of(actor());
    }

    public static synchronized List<Persona> switcherPersonas() {
        return Stream.of("e1", "e3", "e2", "e4").flatMap(id -> findStaff(id).stream()).map(Persona::of).toList();
    }

    public static synchronized Persona switchPersona(String empId) {
        if (findStaff(empId).isEmpty()) {
            throw new IllegalArgumentException("Unknown staff persona: " + empId);
        }
        activePersonaId = empId;
        return activePersona();
    }

    /** The active member of staff, who must be a manager or a lead. */
    private static Staff requireManager(String refusal) {
        var actor = actor();
        if (!actor.canManage()) throw new IllegalStateException(refusal);
        return actor;
    }

    private static Shift requireShift(String shiftId) {
        return findShift(shiftId).orElseThrow(() -> new IllegalArgumentException("Shift not found: " + shiftId));
    }

    /** Gives a shift to someone, or opens it when the id is empty. */
    private static void assign(Shift shift, String empId) {
        SHIFTS.replaceAll(sh -> sh.equals(shift) ? shift.assignedTo(empId, holderName(empId)) : sh);
    }

    public static synchronized List<Shift> claimOpenShift(String shiftId) {
        var shift = requireShift(shiftId);
        if (!shift.isOpen()) {
            throw new IllegalStateException("Shift is already assigned.");
        }
        assign(shift, activePersonaId);
        return shifts();
    }

    public static synchronized List<Shift> addShift(
        String employeeId, String deptCode, String dayKey, String preset, String notes
    ) {
        requireManager("Only Managers or Charge Leads can schedule new shifts. Switch role in the sidebar.");
        add(
            idOrOpen(employeeId),
            blankTo(deptCode, "ER").toUpperCase(Locale.ROOT),
            blankTo(dayKey, "mon").toLowerCase(Locale.ROOT),
            preset,
            orEmpty(notes)
        );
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

    public static synchronized List<Shift> unassignShift(String shiftId) {
        requireManager("Only Managers or Charge Leads can unassign shifts.");
        assign(requireShift(shiftId), "");
        return shifts();
    }

    public static synchronized List<Shift> deleteShift(String shiftId) {
        requireManager("Only Managers or Charge Leads can delete shifts.");
        SHIFTS.remove(requireShift(shiftId));
        return shifts();
    }

    public static synchronized List<SwapRequest> reviewSwap(String swapId, String decision) {
        var actor = requireManager("Only Managers or Charge Leads can review swap requests. Switch role in the sidebar.");
        var swap = SWAPS.stream().filter(sw -> sw.id().equals(swapId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Swap request not found: " + swapId));
        review(swap, "approved".equals(decision), actor.name());
        return swaps();
    }

    public static synchronized List<TimeOffRequest> reviewTimeOff(String reqId, String decision) {
        var actor = requireManager("Only Managers or Charge Leads can review time-off requests. Switch role in the sidebar.");
        var request = TIME_OFF.stream().filter(to -> to.id().equals(reqId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Time-off request not found: " + reqId));
        review(request, "approved".equals(decision), actor.name());
        return timeOff();
    }

    /** Writes the decision on a request. An approved swap moves the shift too. */
    private static void review(StaffRequest request, boolean approved, String reviewer) {
        var decision = approved ? "approved" : "rejected";
        switch (request) {
            case SwapRequest swap -> {
                SWAPS.replaceAll(sw -> sw.equals(swap) ? swap.reviewed(decision, reviewer) : sw);
                if (approved) findShift(swap.shiftId()).ifPresent(shift -> assign(shift, swap.targetId()));
            }
            case TimeOffRequest off -> TIME_OFF.replaceAll(to -> to.equals(off) ? off.reviewed(decision, reviewer) : to);
        }
    }

    public static synchronized List<SwapRequest> createSwap(String shiftId, String targetId, String reason) {
        var cleanReason = orEmpty(reason);
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason (at least 3 characters).");
        }
        var shift = findShift(shiftId)
            .orElseThrow(() -> new IllegalArgumentException("Please select an assigned shift to swap."));
        var actor = actor();
        var target = idOrOpen(targetId);
        SWAPS.addFirst(new SwapRequest(
            "sw" + SWAP_SEQ.incrementAndGet(), shift.id(), actor.id(), actor.name(),
            target, target.isEmpty() ? "Open Pool" : staffName(target),
            shift.deptCode(), shift.deptColor(), shift.summary(), cleanReason, "pending", ""
        ));
        return swaps();
    }

    public static synchronized List<TimeOffRequest> createTimeOff(String dates, String type, String reason) {
        var cleanDates = orEmpty(dates);
        var cleanReason = orEmpty(reason);
        if (cleanDates.length() < 3) {
            throw new IllegalArgumentException("Please enter requested dates (e.g. Next Wed - Thu).");
        }
        if (cleanReason.length() < 3) {
            throw new IllegalArgumentException("Please enter a short reason for your leave.");
        }
        var actor = actor();
        TIME_OFF.addFirst(new TimeOffRequest(
            "to" + OFF_SEQ.incrementAndGet(), actor.id(), actor.name(), actor.deptCode(), actor.deptColor(),
            type == null || type.isEmpty() ? "PTO" : type.trim(), cleanDates, cleanReason, "pending", ""
        ));
        return timeOff();
    }

    public static synchronized RosterSummary apiSummary() {
        var open = (int) SHIFTS.stream().filter(Shift::isOpen).count();
        return new RosterSummary(
            weekLabel(),
            SHIFTS.size() - open,
            open,
            SHIFTS.stream().mapToInt(Shift::hours).sum(),
            (int) employees().stream().filter(StaffWeek::isOvertime).count(),
            pendingRequestsCount(),
            activePersona()
        );
    }
}
