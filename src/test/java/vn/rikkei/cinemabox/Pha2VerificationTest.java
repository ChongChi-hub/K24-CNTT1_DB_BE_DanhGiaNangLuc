package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class Pha2VerificationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void datVeHopLe_tinhTienStandardVaGold() throws Exception {
        // STANDARD (customerId=2), showtimeId=9 (price=80000, available=100), qty=2 -> 160000
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 9, "quantity": 2 }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(9))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        Integer seatsAfter1 = jdbc.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 9", Integer.class);
        assertEquals(98, seatsAfter1);

        // GOLD (customerId=1), showtimeId=13 (price=85000, available=19), qty=3 -> 255000 * 0.95 = 242250
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 1, "showtimeId": 13, "quantity": 3 }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(242250))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        Integer seatsAfter2 = jdbc.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 13", Integer.class);
        assertEquals(16, seatsAfter2);
    }

    @Test
    void datVeSaiDuLieu_vaKhongTonTai_vaThieuGhe() throws Exception {
        // quantity = 6 -> 400 VALIDATION_FAILED
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 9, "quantity": 6 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        // customerId không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 9999, "showtimeId": 9, "quantity": 1 }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // showtimeId=10 có available_seats=0 -> 409 NOT_ENOUGH_SEATS
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 10, "quantity": 1 }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));
    }

    @Test
    void thanhToanBiTuChoi_hoanTacDuLieu() throws Exception {
        int bookingsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        int seatsBefore = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);

        // showtimeId=14 có price=250000, qty=5 -> 1_250_000 > 1_000_000 -> FakePaymentGateway từ chối
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                                """))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        int bookingsAfter = jdbc.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        int seatsAfter = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);

        assertEquals(bookingsBefore, bookingsAfter);
        assertEquals(seatsBefore, seatsAfter);
    }

    @Test
    void rangBuocCoSoDuLieu_chanGheAm() {
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE showtimes SET available_seats = -1 WHERE id = 1"));
    }

    @Test
    void huyVe_traGheVaKiemTraTrangThai() throws Exception {
        int seatsBefore = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 1", Integer.class);

        // Booking id=1 là CONFIRMED, showtime=1, quantity=2
        mvc.perform(post("/api/bookings/1/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        int seatsAfter = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 1", Integer.class);
        assertEquals(seatsBefore + 2, seatsAfter);

        // Huỷ lại lần nữa -> 409 INVALID_STATE
        mvc.perform(post("/api/bookings/1/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        // Vé không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings/9999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void datVeDongThoi_khongBanVuotGhe() throws Exception {
        // showtimeId=7 có available_seats=8, price=90000
        int initialSeats = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 7", Integer.class);
        assertEquals(8, initialSeats);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> tasks = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                ready.countDown();
                start.await();
                MvcResult res = mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        { "customerId": 2, "showtimeId": 7, "quantity": 1 }
                                        """))
                        .andReturn();
                return res.getResponse().getStatus();
            });
        }

        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> task : tasks) {
            futures.add(pool.submit(task));
        }
        ready.await();
        start.countDown();

        int okCount = 0;
        int conflictCount = 0;
        for (Future<Integer> f : futures) {
            int status = f.get();
            if (status == 201) {
                okCount++;
            } else if (status == 409) {
                conflictCount++;
            } else {
                fail("Mã HTTP không mong đợi: " + status);
            }
        }
        pool.shutdown();

        assertEquals(8, okCount);
        assertEquals(12, conflictCount);

        int remainingSeats = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 7", Integer.class);
        assertEquals(0, remainingSeats);

        int missingPaymentRef = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = 7 AND status = 'CONFIRMED' AND payment_ref IS NULL",
                Integer.class);
        assertEquals(0, missingPaymentRef);
    }

    @Test
    void datVeDongThoiLanThanhToanLoi_duLieuVanDung() throws Exception {
        // showtimeId=14 có available_seats=40, price=250000
        int initialSeats = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        assertEquals(40, initialSeats);

        int successThreads = 10; // qty=2 -> 500_000 (thanh toán thành công)
        int failThreads = 6;     // qty=5 -> 1_250_000 (thanh toán từ chối 402)
        int totalThreads = successThreads + failThreads;

        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int i = 0; i < successThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        { "customerId": 2, "showtimeId": 14, "quantity": 2 }
                                        """))
                        .andReturn().getResponse().getStatus();
            }));
        }
        for (int i = 0; i < failThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                                        """))
                        .andReturn().getResponse().getStatus();
            }));
        }

        ready.await();
        start.countDown();

        int created = 0;
        int paymentFailed = 0;
        for (Future<Integer> f : futures) {
            int status = f.get();
            if (status == 201) {
                created++;
            } else if (status == 402) {
                paymentFailed++;
            } else {
                fail("Mã HTTP không mong đợi: " + status);
            }
        }
        pool.shutdown();

        assertEquals(10, created);
        assertEquals(6, paymentFailed);

        int remainingSeats = jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        int soldSeats = jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = 14 AND status = 'CONFIRMED'",
                Integer.class);
        assertEquals(20, soldSeats);
        assertEquals(initialSeats - soldSeats, remainingSeats);
    }
}
