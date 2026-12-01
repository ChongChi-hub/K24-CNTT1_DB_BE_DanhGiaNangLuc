package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class Pha1VerificationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String readSql(String relativePath) throws Exception {
        return Files.readString(Path.of(relativePath));
    }

    @Test
    void sqlInternQueriesExecuteAndReturnExpectedColumns() throws Exception {
        List<Map<String, Object>> i1 = jdbc.queryForList(readSql("sql/intern/i1_phim_tuoi_lon.sql"));
        assertFalse(i1.isEmpty());
        assertTrue(i1.get(0).keySet().stream().map(String::toLowerCase).toList()
                .containsAll(List.of("title", "age_rating", "duration_min")));
        assertEquals("T18", i1.get(0).get("age_rating"));

        List<Map<String, Object>> i2 = jdbc.queryForList(readSql("sql/intern/i2_suat_phim_hanh_dong.sql"));
        assertFalse(i2.isEmpty());
        assertTrue(i2.get(0).keySet().stream().map(String::toLowerCase).toList()
                .containsAll(List.of("title", "room_name", "start_time")));

        List<Map<String, Object>> i3 = jdbc.queryForList(readSql("sql/intern/i3_ve_ngay_05_12.sql"));
        assertFalse(i3.isEmpty());
        assertTrue(i3.get(0).keySet().stream().map(String::toLowerCase).toList()
                .containsAll(List.of("booking_id", "full_name", "title", "start_time", "quantity")));
    }

    @Test
    void sqlFresherQueriesAndRefundsDdlWorkCorrectly() throws Exception {
        jdbc.execute(readSql("sql/fresher/f1_refunds.sql"));

        // Valid insert with defaults for status and created_at
        jdbc.update("INSERT INTO refunds (booking_id, amount, reason) VALUES (1, 100000, 'Bận việc đột xuất')");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM refunds WHERE booking_id = 1");
        assertNotNull(row.get("id"));
        assertEquals("PENDING", row.get("status"));
        assertNotNull(row.get("created_at"));

        // Duplicate booking_id -> rejected
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO refunds (booking_id, amount, reason) VALUES (1, 50000, 'Trùng')"));

        // Non-existent booking_id -> rejected
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO refunds (booking_id, amount, reason) VALUES (9999, 50000, 'Không tồn tại')"));

        // amount <= 0 -> rejected
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO refunds (booking_id, amount, reason) VALUES (2, 0, 'Số tiền 0')"));

        // invalid status -> rejected
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO refunds (booking_id, amount, reason, status) VALUES (2, 50000, 'Sai status', 'DONE')"));

        // F2: revenue by showtime date
        List<Map<String, Object>> f2 = jdbc.queryForList(readSql("sql/fresher/f2_doanh_thu_theo_ngay.sql"));
        assertFalse(f2.isEmpty());
        assertInstanceOf(Date.class, f2.get(0).get("ngay"));
        assertTrue(f2.get(0).keySet().stream().map(String::toLowerCase).toList()
                .containsAll(List.of("ngay", "so_luot_dat", "doanh_thu")));

        // F3: rooms with >= 3 showtimes
        List<Map<String, Object>> f3 = jdbc.queryForList(readSql("sql/fresher/f3_phong_nhieu_suat.sql"));
        assertFalse(f3.isEmpty());
        assertTrue(f3.get(0).keySet().stream().map(String::toLowerCase).toList()
                .containsAll(List.of("room_name", "so_suat", "tong_ghe_trong")));
    }

    @Test
    void movieShowtimesEndpointWorks() throws Exception {
        mvc.perform(get("/api/movies/1/showtimes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].roomName").value("Phòng IMAX"))
                .andExpect(jsonPath("$[0].startTime").value("2026-12-04T19:00:00"))
                .andExpect(jsonPath("$[0].price").value(120000))
                .andExpect(jsonPath("$[0].availableSeats").value(35));

        mvc.perform(get("/api/movies/9/showtimes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mvc.perform(get("/api/movies/9999/showtimes"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void customerApiCrudValidationPaginationAndErrors() throws Exception {
        // Create valid customer without memberLevel -> defaults to STANDARD
        String validJson = """
                {
                  "fullName": "Trần Thị Thu",
                  "email": "thu.tran@example.com",
                  "phone": "0912345678"
                }
                """;
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"));

        // Duplicate email -> 409 CONFLICT
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validJson))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        // Validation failed (bad phone prefix + blank name + bad memberLevel) -> 400 VALIDATION_FAILED
        String invalidJson = """
                {
                  "fullName": "   ",
                  "email": "not-an-email",
                  "phone": "0112345678",
                  "memberLevel": "VIP"
                }
                """;
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("phone")))
                .andExpect(jsonPath("$.details[*].field", hasItem("email")))
                .andExpect(jsonPath("$.details[*].field", hasItem("fullName")))
                .andExpect(jsonPath("$.details[*].field", hasItem("memberLevel")));

        // Malformed JSON -> 400 BAD_REQUEST
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // Get by id
        mvc.perform(get("/api/customers/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("thu.tran@example.com"));

        mvc.perform(get("/api/customers/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // Pagination + filter GOLD
        mvc.perform(get("/api/customers?memberLevel=GOLD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(6))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content", hasSize(3)));

        // Out-of-range page -> 200 empty content
        mvc.perform(get("/api/customers?page=10&size=6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(9));

        // Bad query params -> 400 BAD_REQUEST
        mvc.perform(get("/api/customers?page=-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?size=26"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?memberLevel=PLATINUM"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }
}
