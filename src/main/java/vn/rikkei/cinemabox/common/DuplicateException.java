package vn.rikkei.cinemabox.common;

/** Ném ra khi dữ liệu bị trùng lặp (ví dụ email đã tồn tại). GlobalExceptionHandler chuyển thành 409 CONFLICT. */
public class DuplicateException extends RuntimeException {

    public DuplicateException(String message) {
        super(message);
    }
}
