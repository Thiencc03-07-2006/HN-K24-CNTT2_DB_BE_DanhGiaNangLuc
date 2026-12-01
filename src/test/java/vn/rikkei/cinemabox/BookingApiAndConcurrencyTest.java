package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.booking.BookingResponse;
import vn.rikkei.cinemabox.booking.CreateBookingRequest;
import vn.rikkei.cinemabox.common.ApiError;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Kiểm tra nghiệp vụ đặt vé, hoàn tác khi thanh toán lỗi, huỷ vé và đặt vé đồng thời (4.3).
 * Dùng các bản ghi tách biệt trong mỗi test và dọn sạch ở @AfterEach để không ảnh hưởng dữ liệu mẫu.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BookingApiAndConcurrencyTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdShowtimeIds = new ArrayList<>();
    private final List<Long> createdCustomerIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long showtimeId : createdShowtimeIds) {
            jdbcTemplate.update("DELETE FROM bookings WHERE showtime_id = ?", showtimeId);
            showtimeRepository.deleteById(showtimeId);
        }
        createdShowtimeIds.clear();
        if (!createdCustomerIds.isEmpty()) {
            customerRepository.deleteAllById(createdCustomerIds);
            createdCustomerIds.clear();
        }
    }

    @Test
    void datVeThanhCongStandardTruGheVaCoPaymentRef() {
        Showtime showtime = createTestShowtime(100_000L, 10);
        // Customer 2 trong data.sql là STANDARD
        ResponseEntity<BookingResponse> res = postBooking(new CreateBookingRequest(2L, showtime.getId(), 2));

        assertEquals(HttpStatus.CREATED, res.getStatusCode());
        BookingResponse body = res.getBody();
        assertNotNull(body);
        assertEquals(200_000L, body.totalAmount());
        assertEquals("CONFIRMED", body.status());
        assertNotNull(body.paymentRef());
        assertFalse(body.paymentRef().isBlank());

        Showtime updated = showtimeRepository.findById(showtime.getId()).orElseThrow();
        assertEquals(8, updated.getAvailableSeats());
        assertEquals(1, countBookingsForShowtime(showtime.getId(), "CONFIRMED"));
    }

    @Test
    void khachGoldDuocGiam5PhanTramVaLamTronXuong() {
        // 75001 * 1 * 0.95 = 71250.95 -> làm tròn xuống 71250
        Showtime showtime = createTestShowtime(75_001L, 5);
        // Customer 1 trong data.sql là GOLD
        ResponseEntity<BookingResponse> res = postBooking(new CreateBookingRequest(1L, showtime.getId(), 1));

        assertEquals(HttpStatus.CREATED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertEquals(71_250L, res.getBody().totalAmount());
        assertEquals("CONFIRMED", res.getBody().status());
    }

    @Test
    void datVeQuantityKhongHopLeTra400VaKhongDoiDb() {
        Showtime showtime = createTestShowtime(100_000L, 10);

        ResponseEntity<ApiError> low = postBookingError(new CreateBookingRequest(2L, showtime.getId(), 0));
        assertEquals(HttpStatus.BAD_REQUEST, low.getStatusCode());
        assertEquals("VALIDATION_FAILED", low.getBody().error());

        ResponseEntity<ApiError> high = postBookingError(new CreateBookingRequest(2L, showtime.getId(), 6));
        assertEquals(HttpStatus.BAD_REQUEST, high.getStatusCode());
        assertEquals("VALIDATION_FAILED", high.getBody().error());

        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(0, countAllBookingsForShowtime(showtime.getId()));
    }

    @Test
    void datVeCustomerHoacShowtimeKhongTonTaiTra404() {
        Showtime showtime = createTestShowtime(100_000L, 10);

        ResponseEntity<ApiError> noCust = postBookingError(new CreateBookingRequest(999_999L, showtime.getId(), 1));
        assertEquals(HttpStatus.NOT_FOUND, noCust.getStatusCode());
        assertEquals("NOT_FOUND", noCust.getBody().error());

        ResponseEntity<ApiError> noShow = postBookingError(new CreateBookingRequest(2L, 999_999L, 1));
        assertEquals(HttpStatus.NOT_FOUND, noShow.getStatusCode());
        assertEquals("NOT_FOUND", noShow.getBody().error());

        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(0, countAllBookingsForShowtime(showtime.getId()));
    }

    @Test
    void datVeKhongDuGheTra409NotEnoughSeatsVaKhongDoiDb() {
        Showtime showtime = createTestShowtime(100_000L, 2);

        ResponseEntity<ApiError> res = postBookingError(new CreateBookingRequest(2L, showtime.getId(), 3));
        assertEquals(HttpStatus.CONFLICT, res.getStatusCode());
        assertEquals("NOT_ENOUGH_SEATS", res.getBody().error());

        assertEquals(2, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(0, countAllBookingsForShowtime(showtime.getId()));
    }

    @Test
    void datVeVuaDuGheVaDungHanMuc1TrieuThanhCong() {
        // 250000 * 4 = 1,000,000 <= HAN_MUC, đặt đúng hết 4 ghế còn lại
        Showtime showtime = createTestShowtime(250_000L, 4);

        ResponseEntity<BookingResponse> res = postBooking(new CreateBookingRequest(2L, showtime.getId(), 4));
        assertEquals(HttpStatus.CREATED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertEquals(1_000_000L, res.getBody().totalAmount());
        assertEquals("CONFIRMED", res.getBody().status());
        assertEquals(0, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
    }

    @Test
    void datVeThieuTruongHoacJsonHongTra400() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<ApiError> missingFields = restTemplate.postForEntity(
                "/api/bookings", new HttpEntity<>("{}", headers), ApiError.class);
        assertEquals(HttpStatus.BAD_REQUEST, missingFields.getStatusCode());
        assertEquals("VALIDATION_FAILED", missingFields.getBody().error());
        assertEquals(3, missingFields.getBody().details().size());

        ResponseEntity<ApiError> malformedJson = restTemplate.postForEntity(
                "/api/bookings", new HttpEntity<>("{broken", headers), ApiError.class);
        assertEquals(HttpStatus.BAD_REQUEST, malformedJson.getStatusCode());
        assertEquals("BAD_REQUEST", malformedJson.getBody().error());
    }

    @Test
    void thanhToanBiTuChoiTra402VaRollbackHoanToan() {
        // 250000 * 5 = 1,250,000 > 1,000,000 -> FakePaymentGateway ném PaymentFailedException
        Showtime showtime = createTestShowtime(250_000L, 10);

        ResponseEntity<ApiError> res = postBookingError(new CreateBookingRequest(2L, showtime.getId(), 5));
        assertEquals(HttpStatus.PAYMENT_REQUIRED, res.getStatusCode());
        assertEquals("PAYMENT_FAILED", res.getBody().error());

        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(0, countAllBookingsForShowtime(showtime.getId()));
    }

    @Test
    void huyVeConfirmedTraLaiGheVaChanHuyLapLai() {
        Showtime showtime = createTestShowtime(100_000L, 10);
        ResponseEntity<BookingResponse> created = postBooking(new CreateBookingRequest(2L, showtime.getId(), 4));
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        Long bookingId = created.getBody().id();
        assertEquals(6, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        // Huỷ lần 1 -> 200 CANCELLED, hoàn 4 ghế về 10
        ResponseEntity<BookingResponse> cancelled = restTemplate.postForEntity(
                "/api/bookings/" + bookingId + "/cancel", null, BookingResponse.class);
        assertEquals(HttpStatus.OK, cancelled.getStatusCode());
        assertEquals("CANCELLED", cancelled.getBody().status());
        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        // Huỷ lần 2 -> 409 INVALID_STATE, ghế không bị cộng lại
        ResponseEntity<ApiError> secondCancel = restTemplate.postForEntity(
                "/api/bookings/" + bookingId + "/cancel", null, ApiError.class);
        assertEquals(HttpStatus.CONFLICT, secondCancel.getStatusCode());
        assertEquals("INVALID_STATE", secondCancel.getBody().error());
        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());

        // Huỷ vé không tồn tại -> 404 NOT_FOUND
        ResponseEntity<ApiError> notFound = restTemplate.postForEntity(
                "/api/bookings/999999/cancel", null, ApiError.class);
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatusCode());
        assertEquals("NOT_FOUND", notFound.getBody().error());
    }

    @Test
    void datVeDongThoiCungMotSuatKhongBanVuotGhe() throws Exception {
        int initialSeats = 15;
        int totalRequests = 40;
        Showtime showtime = createTestShowtime(100_000L, initialSeats);

        List<Integer> statusCodes = runConcurrently(totalRequests, i -> {
            ResponseEntity<String> res = restTemplate.postForEntity(
                    "/api/bookings",
                    new CreateBookingRequest(2L, showtime.getId(), 1),
                    String.class);
            return res.getStatusCode().value();
        });

        long createdCount = statusCodes.stream().filter(s -> s == 201).count();
        long conflictCount = statusCodes.stream().filter(s -> s == 409).count();

        assertEquals(initialSeats, createdCount);
        assertEquals(totalRequests - initialSeats, conflictCount);
        assertEquals(totalRequests, createdCount + conflictCount);

        int remainingSeats = showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats();
        int soldSeats = sumConfirmedQuantity(showtime.getId());
        assertEquals(0, remainingSeats);
        assertEquals(initialSeats, remainingSeats + soldSeats);
        assertEquals(0, countConfirmedWithoutPaymentRef(showtime.getId()));
    }

    @Test
    void datVeDongThoiHaiSuatCungLucKhongSuatNaoBanVuot() throws Exception {
        Showtime s1 = createTestShowtime(100_000L, 10);
        Showtime s2 = createTestShowtime(120_000L, 8);

        List<Integer> statusCodes = runConcurrently(30, i -> {
            Long targetShowtimeId = (i % 2 == 0) ? s1.getId() : s2.getId();
            return restTemplate.postForEntity(
                    "/api/bookings",
                    new CreateBookingRequest(2L, targetShowtimeId, 1),
                    String.class).getStatusCode().value();
        });

        assertTrue(statusCodes.stream().allMatch(s -> s == 201 || s == 409));

        int rem1 = showtimeRepository.findById(s1.getId()).orElseThrow().getAvailableSeats();
        int rem2 = showtimeRepository.findById(s2.getId()).orElseThrow().getAvailableSeats();
        assertEquals(0, rem1);
        assertEquals(0, rem2);
        assertEquals(10, rem1 + sumConfirmedQuantity(s1.getId()));
        assertEquals(8, rem2 + sumConfirmedQuantity(s2.getId()));
    }

    @Test
    void datVeDongThoiLanThanhToanLoiDuLieuVaMaTraVeVanDung() throws Exception {
        int initialSeats = 10;
        Showtime showtime = createTestShowtime(250_000L, initialSeats);
        Customer customer = createTestCustomer("GOLD");

        // 10 luồng đặt 2 vé (GOLD: 250000*2*0.95 = 475000 -> thành công, đủ 10 ghế cho 5 luồng)
        // 10 luồng đặt 5 vé (GOLD: 250000*5*0.95 = 1187500 -> vượt 1 triệu -> 402 hoặc 409 nếu hết đủ 5 ghế)
        List<Map.Entry<Integer, Integer>> results = runConcurrently(20, i -> {
            int qty = (i % 2 == 0) ? 2 : 5;
            ResponseEntity<String> res = restTemplate.postForEntity(
                    "/api/bookings",
                    new CreateBookingRequest(customer.getId(), showtime.getId(), qty),
                    String.class);
            return Map.entry(qty, res.getStatusCode().value());
        });

        long successQty2 = results.stream().filter(e -> e.getKey() == 2 && e.getValue() == 201).count();
        long conflictQty2 = results.stream().filter(e -> e.getKey() == 2 && e.getValue() == 409).count();
        long failedOrConflictQty5 = results.stream()
                .filter(e -> e.getKey() == 5 && (e.getValue() == 402 || e.getValue() == 409))
                .count();

        assertEquals(5, successQty2);
        assertEquals(5, conflictQty2);
        assertEquals(10, failedOrConflictQty5);

        int remainingSeats = showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats();
        int soldSeats = sumConfirmedQuantity(showtime.getId());
        assertEquals(0, remainingSeats);
        assertEquals(initialSeats, remainingSeats + soldSeats);
        assertEquals(0, countConfirmedWithoutPaymentRef(showtime.getId()));
    }

    @Test
    void huyVeDongThoiChiHoanGheMotLan() throws Exception {
        Showtime showtime = createTestShowtime(100_000L, 10);
        BookingResponse created = postBooking(new CreateBookingRequest(2L, showtime.getId(), 3)).getBody();
        assertNotNull(created);

        List<Integer> codes = runConcurrently(10, i -> restTemplate.postForEntity(
                "/api/bookings/" + created.id() + "/cancel", null, String.class).getStatusCode().value());

        assertEquals(1, codes.stream().filter(c -> c == 200).count());
        assertEquals(9, codes.stream().filter(c -> c == 409).count());
        assertEquals(10, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
    }

    @Test
    void tranhChapHaiLuongDat4VeKhiChiCon5Ghe() throws Exception {
        Showtime showtime = createTestShowtime(100_000L, 5);
        List<Integer> codes = runConcurrently(2, i -> restTemplate.postForEntity(
                "/api/bookings",
                new CreateBookingRequest(2L, showtime.getId(), 4),
                String.class).getStatusCode().value());

        assertEquals(1, codes.stream().filter(c -> c == 201).count());
        assertEquals(1, codes.stream().filter(c -> c == 409).count());
        assertEquals(1, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(4, sumConfirmedQuantity(showtime.getId()));
    }

    @Test
    void baLuongDat3_3_4VeKhiCon10GheDeuThanhCong() throws Exception {
        Showtime showtime = createTestShowtime(100_000L, 10);
        int[] quantities = {3, 3, 4};

        List<Integer> codes = runConcurrently(3, i -> restTemplate.postForEntity(
                "/api/bookings",
                new CreateBookingRequest(2L, showtime.getId(), quantities[i]),
                String.class).getStatusCode().value());

        assertEquals(3, codes.stream().filter(c -> c == 201).count());
        assertEquals(0, showtimeRepository.findById(showtime.getId()).orElseThrow().getAvailableSeats());
        assertEquals(10, sumConfirmedQuantity(showtime.getId()));
    }

    private ResponseEntity<BookingResponse> postBooking(CreateBookingRequest req) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity("/api/bookings", new HttpEntity<>(req, headers), BookingResponse.class);
    }

    private ResponseEntity<ApiError> postBookingError(CreateBookingRequest req) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity("/api/bookings", new HttpEntity<>(req, headers), ApiError.class);
    }

    private Showtime createTestShowtime(long price, int availableSeats) {
        Showtime st = new Showtime();
        st.setMovie(movieRepository.findById(1L).orElseThrow());
        st.setRoom(roomRepository.findById(1L).orElseThrow());
        st.setStartTime(LocalDateTime.of(2026, 12, 20, 19, 0, 0));
        st.setPrice(price);
        st.setAvailableSeats(availableSeats);
        Showtime saved = showtimeRepository.save(st);
        createdShowtimeIds.add(saved.getId());
        return saved;
    }

    private Customer createTestCustomer(String level) {
        Customer c = new Customer();
        c.setFullName("Test Concurrent");
        c.setEmail("concurrent." + System.nanoTime() + "@example.com");
        c.setMemberLevel(level);
        Customer saved = customerRepository.save(c);
        createdCustomerIds.add(saved.getId());
        return saved;
    }

    private int countBookingsForShowtime(Long showtimeId, String status) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = ?",
                Integer.class, showtimeId, status);
        return count == null ? 0 : count;
    }

    private int countAllBookingsForShowtime(Long showtimeId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ?",
                Integer.class, showtimeId);
        return count == null ? 0 : count;
    }

    private int sumConfirmedQuantity(Long showtimeId) {
        Integer sum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        return sum == null ? 0 : sum;
    }

    private int countConfirmedWithoutPaymentRef(Long showtimeId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' AND (payment_ref IS NULL OR payment_ref = '')",
                Integer.class, showtimeId);
        return count == null ? 0 : count;
    }

    @FunctionalInterface
    private interface IndexedTask<T> {
        T run(int index) throws Exception;
    }

    private <T> List<T> runConcurrently(int threads, IndexedTask<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                Callable<T> callable = () -> {
                    ready.countDown();
                    start.await();
                    return task.run(idx);
                };
                futures.add(pool.submit(callable));
            }
            ready.await();
            start.countDown();
            List<T> results = new ArrayList<>(threads);
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}

