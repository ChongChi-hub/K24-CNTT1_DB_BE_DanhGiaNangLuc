package vn.rikkei.cinemabox.booking;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Nghiệp vụ đặt vé và huỷ vé.
 * Dùng khoá bi quan (PESSIMISTIC_WRITE / SELECT ... FOR UPDATE) trên suất chiếu
 * trong transaction để tuần tự hoá các giao dịch cùng suất chiếu, đảm bảo không bán
 * vượt ghế, không từ chối nhầm khi giao dịch trước bị lỗi thanh toán, và tự động
 * rollback toàn bộ thay đổi khi PaymentGateway ném PaymentFailedException.
 */
@Service
public class BookingService {

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(
            BookingRepository bookingRepository,
            CustomerRepository customerRepository,
            ShowtimeRepository showtimeRepository,
            PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
    }

    @Transactional
    public BookingResponse create(CreateBookingRequest req) {
        Customer customer = customerRepository.findById(req.customerId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + req.customerId()));

        Showtime showtime = showtimeRepository.findByIdForUpdate(req.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + req.showtimeId()));

        if (showtime.getAvailableSeats() < req.quantity()) {
            throw new NotEnoughSeatsException("Suất chiếu id=" + req.showtimeId() + " không đủ ghế trống");
        }

        long rawTotal = showtime.getPrice() * req.quantity();
        long totalAmount = "GOLD".equals(customer.getMemberLevel())
                ? (rawTotal * 95) / 100
                : rawTotal;

        // Nếu cổng thanh toán từ chối (PaymentFailedException), transaction tự động rollback
        String paymentRef = paymentGateway.charge(req.customerId(), totalAmount);

        showtime.setAvailableSeats(showtime.getAvailableSeats() - req.quantity());

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(req.quantity());
        booking.setTotalAmount(totalAmount);
        booking.setStatus("CONFIRMED");
        booking.setPaymentRef(paymentRef);

        Booking saved = bookingRepository.save(booking);
        return BookingResponse.from(saved);
    }

    @Transactional
    public BookingResponse cancel(Long bookingId) {
        int updated = bookingRepository.markCancelledIfConfirmed(bookingId);
        if (updated == 0) {
            if (!bookingRepository.existsById(bookingId)) {
                throw new ResourceNotFoundException("Không tìm thấy vé id=" + bookingId);
            }
            throw new InvalidStateException("Vé id=" + bookingId + " không ở trạng thái CONFIRMED");
        }

        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + bookingId));
        showtimeRepository.releaseSeats(booking.getShowtime().getId(), booking.getQuantity());
        return BookingResponse.from(booking);
    }
}
