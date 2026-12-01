package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * Kiểm tra các câu truy vấn SQL (4.1, 4.2) và ràng buộc schema.sql trên H2 chế độ MySQL độc lập.
 */
class SqlQueriesAndSchemaTest {

    private Connection conn;

    @BeforeEach
    void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:sqlverify;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        executeScript(Path.of("src/main/resources/schema.sql"));
        executeScript(Path.of("src/main/resources/data.sql"));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (conn != null && !conn.isClosed()) {
            try (Statement st = conn.createStatement()) {
                st.execute("DROP ALL OBJECTS");
            }
            conn.close();
        }
    }

    @Test
    void i1PhimTuoiLonDungCotVaSapXep() throws Exception {
        String sql = readSql("sql/intern/i1_phim_tuoi_lon.sql");
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertColumns(rs.getMetaData(), List.of("TITLE", "AGE_RATING", "DURATION_MIN"));
            List<String> rows = new ArrayList<>();
            while (rs.next()) {
                String rating = rs.getString("age_rating");
                assertTrue(rating.equals("T16") || rating.equals("T18"));
                rows.add(rating + "|" + rs.getString("title"));
            }
            assertEquals(List.of(
                    "T18|Ngôi Nhà Trong Sương",
                    "T16|Hành Tinh Cát Đỏ",
                    "T16|Mật Mã Biển Đông"), rows);
        }
    }

    @Test
    void i2SuatPhimHanhDongDungBienThoiGianVaSapXep() throws Exception {
        // Bổ sung suất có mili-giây sát biên để kiểm tra điều kiện < '2026-12-07 00:00:00'
        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                    + "VALUES (1, 1, '2026-12-06 23:59:59.500', 100000, 10)");
            st.execute("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                    + "VALUES (1, 1, '2026-12-07 00:00:00.000', 100000, 10)");
        }

        String sql = readSql("sql/intern/i2_suat_phim_hanh_dong.sql");
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertColumns(rs.getMetaData(), List.of("TITLE", "ROOM_NAME", "START_TIME"));
            List<String> titlesAndTimes = new ArrayList<>();
            while (rs.next()) {
                titlesAndTimes.add(rs.getString("title") + "|" + rs.getTimestamp("start_time"));
            }
            assertTrue(titlesAndTimes.stream().anyMatch(s -> s.contains("2026-12-06 23:59:59.5")));
            assertTrue(titlesAndTimes.stream().noneMatch(s -> s.contains("2026-12-07 00:00:00")));
            assertEquals(8, titlesAndTimes.size());
        }
    }

    @Test
    void i3VeNgay0512ChiLayConfirmedVaDungSapXep() throws Exception {
        String sql = readSql("sql/intern/i3_ve_ngay_05_12.sql");
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertColumns(rs.getMetaData(), List.of("BOOKING_ID", "FULL_NAME", "TITLE", "START_TIME", "QUANTITY"));
            List<Long> bookingIds = new ArrayList<>();
            while (rs.next()) {
                bookingIds.add(rs.getLong("booking_id"));
            }
            assertEquals(List.of(13L, 2L, 12L, 5L, 6L, 9L, 7L, 14L), bookingIds);
        }
    }

    @Test
    void f1RefundsTaoBangVaChanDuLieuSai() throws Exception {
        executeScript(Path.of("sql/fresher/f1_refunds.sql"));

        try (Statement st = conn.createStatement()) {
            // Chèn hợp lệ dùng default status và created_at
            st.execute("INSERT INTO refunds (booking_id, amount, reason) VALUES (1, 100000, 'Khách bận đột xuất')");
            try (ResultSet rs = st.executeQuery("SELECT id, status, created_at FROM refunds WHERE booking_id = 1")) {
                assertTrue(rs.next());
                assertEquals(1L, rs.getLong("id"));
                assertEquals("PENDING", rs.getString("status"));
                assertNotNull(rs.getTimestamp("created_at"));
            }

            // Chặn booking_id không tồn tại
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (9999, 50000, 'Không tồn tại')"));

            // Chặn trùng booking_id
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (1, 50000, 'Trùng booking')"));

            // Chặn amount <= 0
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (2, 0, 'Amount bằng 0')"));
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (2, -10, 'Amount âm')"));

            // Chặn status không hợp lệ
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason, status) VALUES (2, 50000, 'Sai status', 'DONE')"));

            // Chặn NULL ở cột bắt buộc
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (NULL, 50000, 'Null booking')"));
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (2, NULL, 'Null amount')"));
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (2, 50000, NULL)"));
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason, status) VALUES (2, 50000, 'Null status', NULL)"));
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason, created_at) VALUES (2, 50000, 'Null created_at', NULL)"));

            // Chấp nhận đúng 200 ký tự, trạng thái APPROVED và REJECTED
            String exact200Reason = "a".repeat(200);
            st.execute("INSERT INTO refunds (booking_id, amount, reason, status) VALUES (2, 50000, '" + exact200Reason + "', 'APPROVED')");
            st.execute("INSERT INTO refunds (booking_id, amount, reason, status) VALUES (3, 50000, 'Hoàn hợp lệ', 'REJECTED')");

            // Chặn reason quá 200 ký tự
            String tooLongReason = "a".repeat(201);
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO refunds (booking_id, amount, reason) VALUES (4, 50000, '" + tooLongReason + "')"));
        }
    }

    @Test
    void f2DoanhThuTheoNgayChiTinhConfirmed() throws Exception {
        // Ngày mới chỉ có vé CANCELLED -> không được xuất hiện trong kết quả
        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                    + "VALUES (1, 1, '2026-12-10 18:00:00', 100000, 10)");
            st.execute("INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status, payment_ref) "
                    + "VALUES (1, 15, 2, 200000, 'CANCELLED', NULL)");
        }

        String sql = readSql("sql/fresher/f2_doanh_thu_theo_ngay.sql");
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();
            assertColumns(meta, List.of("NGAY", "SO_LUOT_DAT", "DOANH_THU"));
            assertEquals(Types.DATE, meta.getColumnType(1));

            List<String> summary = new ArrayList<>();
            while (rs.next()) {
                Date ngay = rs.getDate("ngay");
                summary.add(ngay.toString() + "|" + rs.getLong("so_luot_dat") + "|" + rs.getLong("doanh_thu"));
            }
            assertEquals(List.of(
                    "2026-12-04|4|1331000",
                    "2026-12-05|8|1709500",
                    "2026-12-06|1|170000"), summary);
        }
    }

    @Test
    void f3PhongNhieuSuatDungHavingVaSapXep() throws Exception {
        // Thêm phòng mới chỉ có 2 suất -> HAVING >= 3 phải loại bỏ
        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO rooms (name, total_seats) VALUES ('Phòng Nhỏ', 40)");
            st.execute("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                    + "VALUES (1, 5, '2026-12-11 18:00:00', 80000, 20)");
            st.execute("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                    + "VALUES (1, 5, '2026-12-11 20:00:00', 80000, 20)");
        }

        String sql = readSql("sql/fresher/f3_phong_nhieu_suat.sql");
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertColumns(rs.getMetaData(), List.of("ROOM_NAME", "SO_SUAT", "TONG_GHE_TRONG"));
            List<String> rows = new ArrayList<>();
            while (rs.next()) {
                rows.add(rs.getString("room_name") + "|" + rs.getLong("so_suat") + "|" + rs.getLong("tong_ghe_trong"));
            }
            assertEquals(List.of(
                    "Phòng 1|4|199",
                    "Phòng IMAX|4|148",
                    "Phòng 2|3|125",
                    "Phòng 3|3|80"), rows);
        }
    }

    @Test
    void schemaChanAvailableSeatsAm() throws Exception {
        try (Statement st = conn.createStatement()) {
            assertThrows(SQLException.class, () ->
                    st.executeUpdate("UPDATE showtimes SET available_seats = -1 WHERE id = 1"));
        }
    }

    private String readSql(String relativePath) throws Exception {
        return Files.readString(Path.of(relativePath), StandardCharsets.UTF_8);
    }

    private void executeScript(Path path) throws Exception {
        ScriptUtils.executeSqlScript(conn, new FileSystemResource(path));
    }

    private void assertColumns(ResultSetMetaData meta, List<String> expected) throws SQLException {
        assertEquals(expected.size(), meta.getColumnCount());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), meta.getColumnLabel(i + 1).toUpperCase());
        }
    }
}
