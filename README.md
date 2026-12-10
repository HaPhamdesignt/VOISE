# SmartPay Voice

Bản demo Android 10 trở lên. Ứng dụng theo dõi thông báo từ ZaloPay, MoMo, TPBank Mobile, VCB Digibank và VietinBank iPay qua `NotificationListenerService`, ghi nhận tiền vào và đọc số tiền bằng giọng tiếng Việt trên thiết bị.

## Cài và dùng

1. Mở [GitHub Actions](https://github.com/HaPhamdesignt/VOISE/actions/workflows/build-apk.yml), chọn lượt chạy thành công và tải **SmartPayVoice-V0.1-debug-apk**. Giải nén và cài APK trên Android.
2. Trong SmartPay Voice, chọn **Mở cài đặt quyền** và cấp quyền truy cập thông báo. Trên một số thiết bị Android, ứng dụng cài từ APK cần bật **Cho phép cài đặt bị hạn chế** trong trang thông tin ứng dụng trước khi cấp quyền.
3. Bật thông báo giao dịch trong ứng dụng ngân hàng hoặc ví. Trong SmartPay Voice, chọn nguồn theo dõi, cài giọng tiếng Việt ngoại tuyến trong cài đặt đọc văn bản của Android và dùng **Nghe thử** để kiểm tra âm lượng và tốc độ. Âm thanh dùng đầu ra media của hệ thống.
4. Trang **Tổng quan** và **Lịch sử** tổng hợp theo ngày trên thiết bị. Bật quyền đọc thông báo để nhận giao dịch khi rời ứng dụng hoặc khóa màn hình. Khả năng nhận còn phụ thuộc quyền hệ thống, thiết bị và nội dung thông báo nguồn.

## Phạm vi demo và dữ liệu

- Đã cấu hình năm mã gói theo Google Play. Bộ kiểm thử sử dụng thông báo giả lập. Mẫu thực tế từ từng ngân hàng và ví vẫn cần được xác minh.
- Bộ phân tích yêu cầu dấu hiệu tiền vào và số tiền VND, bỏ qua OTP, thông báo số dư và các trường hợp mơ hồ. Báo cáo phản ánh thông báo đã ghi nhận trên máy. Việc kiểm tra tiền đã vào tài khoản cần đối chiếu với ngân hàng hoặc ví.
- Lịch sử chỉ giữ số tiền, nguồn, thời điểm và mã đối chiếu một chiều để chống ghi trùng. Ứng dụng xử lý trên thiết bị và chỉ chọn giọng tiếng Việt ngoại tuyến.
- Ứng dụng kiểm tra trùng theo lần gửi và theo nội dung, số tiền cùng mã thông báo trong 90 giây. Nếu ứng dụng nguồn thay đổi các dấu hiệu này, kết quả đối chiếu sẽ phụ thuộc vào định dạng thông báo.

## Build và kiểm thử

Cần JDK 17, Android SDK Platform 35 và Build Tools 35.0.0. Dùng Gradle wrapper từ gốc repository.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

APK debug đã ký được tạo tại `app/build/outputs/apk/debug/app-debug.apk`.
