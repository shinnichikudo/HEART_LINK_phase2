# Heartlink — Backend ứng dụng hẹn hò, Phase 1

## 1. Bài toán và phạm vi

Heartlink giúp người dùng tìm người muốn làm quen, ghép đôi khi cả hai cùng thích nhau và nhắn tin sau khi ghép đôi. Ví dụ: Anna thích Bình thì hệ thống chỉ lưu lượt thích. Khi Bình cũng thích Anna, hệ thống tạo một **match** (cặp ghép đôi), thông báo cho hai người và cho phép họ trò chuyện.

Người dùng có thể tạo tài khoản, đăng nhập, chỉnh sửa hồ sơ và xem hồ sơ của người khác để chọn thích hoặc bỏ qua. Khi hai người cùng thích nhau, hệ thống sẽ ghép đôi, gửi thông báo và cho phép họ nhắn tin. Người dùng cũng có thể xem danh sách những người đã ghép đôi với mình hoặc hủy ghép đôi.

**Tech stack**

| Công nghệ | Mục đích |
|---|---|
| Java 21, Spring Boot 4.1.1 | Xây dựng backend và API |
| Spring Data JPA, Hibernate | Đọc/ghi database |
| PostgreSQL 16 | Lưu dữ liệu |
| JWT, BCrypt | Xác thực và băm mật khẩu |
| SSE | Gửi thông báo trực tiếp |
| OpenAPI, Swagger UI | Mô tả và gọi thử API |
| Maven, Docker Compose | Build và chạy dự án |

## 2. Kiến trúc dự án và tổ chức mã nguồn

Dự án dùng kiến trúc **monolithic**: các chức năng đăng nhập, quẹt, match, chat và thông báo cùng chạy trong **một ứng dụng Spring Boot**, dùng chung **một database PostgreSQL**.

Mã nguồn chia theo chức năng: `auth`, `user`, `recommendation`, `swipe`, `match`, `chat`, `notification`. Mỗi module giữ controller, service và DTO của mình; entity và repository nằm trong các package dùng chung.


Luồng xử lý request bên trong ứng dụng:

```text
Client → JWT filter → Controller → Service → Repository → PostgreSQL
```

Controller nhận request; service kiểm tra quy tắc và xử lý nghiệp vụ; repository đọc/ghi database. Entity mô tả dữ liệu lưu trong bảng, còn DTO chọn các trường được nhận/trả qua API, tránh đưa mật khẩu băm ra ngoài.

```text
heartlink/
├── pom.xml, mvnw, mvnw.cmd        # Thư viện và công cụ build Maven
├── Dockerfile, docker-compose.yml # Đóng gói và chạy app + database
├── openapi.yaml, seed/seed.sql    # Đặc tả API và dữ liệu demo
└── src/
    ├── main/java/com/example/heartlink/
    │   ├── HeartlinkApplication.java # Điểm khởi động
    │   ├── auth/                    # Đăng ký, đăng nhập, refresh, logout
    │   ├── user/                    # Xem và sửa hồ sơ của mình
    │   ├── recommendation/          # Lấy hồ sơ chưa quẹt
    │   ├── swipe/                   # Like/pass, kiểm tra like hai chiều
    │   ├── match/                   # Tạo, xem và hủy cặp ghép đôi
    │   ├── chat/                    # Gửi và đọc tin nhắn theo match
    │   ├── notification/            # Lịch sử thông báo và kết nối SSE
    │   ├── entity/, repository/     # Dữ liệu và truy vấn
    │   └── common/                  # JWT và xử lý lỗi chung
    ├── main/resources/              # Cấu hình thường và Docker
    └── test/java/                   # Kiểm thử
```

Database có 6 bảng: `users` (tài khoản), `swipes` (like/pass), `matches` (cặp ghép đôi), `messages` (tin nhắn), `notifications` (thông báo), `refresh_tokens` (token đã hash).

Mục 5 của Phase 2 bổ sung hai cột nullable trên `swipes`: `idempotency_key` và `response_match_id`, cùng unique constraint `(swiper_id, idempotency_key)`. Key và kết quả gốc được lưu trong cùng transaction với swipe, match và thông báo; lỗi sẽ rollback cả key. Cấu hình development `ddl-auto=update` cập nhật schema khi khởi động. Các swipe cũ không có key vẫn giữ nguyên dữ liệu và hành vi `409` khi quẹt lại.

Hai yêu cầu kỹ thuật cần giữ khi sửa code:

- **Không lưu dở dang luồng match:** swipe mới, match và hai thông báo cùng nằm trong transaction; lỗi làm rollback thì hoàn tác các thay đổi đó. Mã nguồn hiện mặc định lấy advisory lock theo cặp user, giữ đến khi transaction kết thúc: A–B và B–A dùng chung khóa, còn A–B và A–C dùng khóa khác nhau. Chế độ khóa hai dòng user theo ID tăng dần vẫn được giữ để đối chiếu Phase 1. Sự kiện SSE chỉ được gửi sau khi commit thành công.
- **Không gửi tin sau khi hủy match:** thao tác gửi giữ khóa dòng match đến cuối transaction. Thao tác hủy cập nhật cùng dòng nên phải chờ nhau; nếu hủy hoàn tất trước thì gửi sau bị từ chối.

## 3. Luồng sử dụng và quy tắc nghiệp vụ

1. **Đăng ký, đăng nhập:** người dùng đăng nhập bằng email và mật khẩu. Backend trả token để xác định tài khoản trong các lần gọi API tiếp theo. Mật khẩu được hash bằng BCrypt trước khi lưu.
2. **Xem hồ sơ:** người dùng có thể xem/sửa tên và giới thiệu của mình. Danh sách gợi ý loại chính mình và những người mình đã quẹt; hiện chỉ sắp xếp theo ID, chưa chọn theo tuổi, vị trí hay sở thích.
3. **Quẹt hồ sơ:** `like` là thích, `pass` là bỏ qua. Không được tự quẹt hoặc quẹt cùng một người nhiều lần. Người đã like mình vẫn xuất hiện nếu mình chưa quẹt họ.
4. **Tạo match:** khi có like hai chiều, backend tạo match ngay trong lần quẹt thứ hai và ghi một thông báo cho mỗi người. Trong database, ID nhỏ luôn nằm ở `user_a_id`, ID lớn ở `user_b_id` để lưu cặp theo cùng một thứ tự.
5. **Chat:** chỉ hai người trong match đang hoạt động được gửi và đọc tin. Nội dung không được chỉ có khoảng trắng, tối đa 2.000 ký tự Java. Client gọi lại API định kỳ để lấy tin mới (polling); hiện chưa có chat realtime, ảnh hay trạng thái đã xem.
6. **Hủy match:** một trong hai người có thể hủy. Backend đổi trạng thái sang `CANCELLED`, giữ dữ liệu cũ nhưng chặn các yêu cầu gửi/đọc tin mới sau khi hủy. Swipe cũ vẫn còn nên không thể quẹt lại để tạo match mới.
7. **Thông báo:** người dùng xem lịch sử hoặc mở kết nối SSE để server gửi thông báo match mới xuống khi đang kết nối. SSE giữ kết nối HTTP để gửi nhiều sự kiện. Thông báo đã lưu vẫn đọc được khi người dùng quay lại app, kể cả sau khi hủy match.

## 4. API và cách xem đặc tả

Đặc tả nằm trong **[heartlink/openapi.yaml](heartlink/openapi.yaml)**. Có thể mở file bằng công cụ hỗ trợ preview OpenAPI, chẳng hạn Swagger Editor. Khi ứng dụng đang chạy, mở [Swagger UI](http://localhost:8080/swagger-ui/index.html) để xem và gọi thử API; bản đặc tả do ứng dụng sinh ra nằm tại `/v3/api-docs`.

Các API nghiệp vụ cần header `Authorization: Bearer <access_token>`, ngoại trừ nhóm `/api/v1/auth/**`. Backend lấy danh tính từ token; client không tự chọn người gửi tin hoặc người thực hiện lượt quẹt.

| API | Công việc |
|---|---|
| `POST /api/v1/auth/register` | Tạo tài khoản |
| `POST /api/v1/auth/login` | Đăng nhập, nhận access token và refresh token |
| `POST /api/v1/auth/refresh` | Đổi refresh token còn hiệu lực lấy bộ token mới |
| `POST /api/v1/auth/logout` | Thu hồi refresh token được gửi lên |
| `GET /api/v1/users/me` | Xem hồ sơ của mình |
| `PATCH /api/v1/users/me` | Sửa tên, giới thiệu; `bio: null` để xóa giới thiệu |
| `GET /api/v1/recommendations?limit=20&cursor={next_cursor}` | Lấy hồ sơ chưa quẹt; bỏ `cursor` ở trang đầu, dùng `next_cursor` để lấy trang tiếp |
| `POST /api/v1/swipes` | Gửi `{ "target_id": 2, "action": "like" }` hoặc `pass` |
| `GET /api/v1/matches?limit=20&offset=0` | Xem các match đang hoạt động |
| `DELETE /api/v1/matches/{id}` | Hủy match |
| `POST /api/v1/matches/{matchId}/messages` | Gửi `{ "content": "Chào bạn!" }` |
| `GET /api/v1/matches/{matchId}/messages?limit=20` | Đọc tin; gửi tiếp `before=next_before` để lấy tin cũ |
| `GET /api/v1/notifications?limit=20` | Đọc thông báo; gửi tiếp `cursor=next_cursor` để lấy trang cũ |
| `GET /api/v1/notifications/stream` | Mở SSE nhận sự kiện `match.created` |

API dùng mã HTTP thông thường: `200/201` khi thành công, `204` khi hủy/logout thành công, `400` khi đầu vào không hợp lệ, `401` khi xác thực không hợp lệ, `403` khi thiếu quyền, `404` khi không tìm thấy tài nguyên theo quy tắc API và `409` khi email/lượt quẹt bị trùng. Lỗi nghiệp vụ có dạng:

```json
{ "error": { "code": "ALREADY_SWIPED", "message": "You have already swiped this user" } }
```

Để gửi lại swipe khi mất phản hồi, client tạo key riêng cho mỗi lượt quẹt (ví dụ UUID) và gửi **ngay từ request đầu tiên**:

```http
POST /api/v1/swipes
Authorization: Bearer <access_token>
Idempotency-Key: swipe-request-001
Content-Type: application/json

{ "target_id": 2, "action": "like" }
```

- Cùng tài khoản, key, `target_id` và `action`: trả lại `201` với đúng `swipe_id`, `matched` và `match` của lần thành công đầu tiên; không ghi thêm swipe, match hoặc thông báo. Key được giữ cùng bản ghi swipe, không tự hết hạn.
- Kết quả replay là kết quả tại thời điểm yêu cầu gốc. Nếu lần đầu chưa match rồi đối phương like lại, replay vẫn trả `matched: false`. Nếu lần đầu tạo match rồi match bị hủy, replay vẫn trả thông tin match gốc; dùng `GET /api/v1/matches` để xem match đang hoạt động.
- Dùng lại key cho `target_id` hoặc `action` khác: `409 IDEMPOTENCY_KEY_REUSED`. Dùng key mới cho hồ sơ đã quẹt, kể cả swipe cũ chưa có key: `409 ALREADY_SWIPED`.
- Key gồm 1–128 ký tự ASCII hiển thị, không có khoảng trắng. Có thể dùng trường body `idempotency_key` thay header; nếu gửi cả hai thì giá trị phải giống nhau. Key không hợp lệ hoặc hai nguồn khác nhau trả `400 VALIDATION_ERROR`. Các tài khoản khác nhau được dùng cùng giá trị key.
- Không gửi key: giữ hành vi Phase 1, quẹt lại trả `409 ALREADY_SWIPED`. Cơ chế replay không còn được bật bằng cờ `heartlink.swipe.idempotent-replay`.

Access token mặc định sống 1 giờ, refresh token sống 7 ngày. Database chỉ lưu hash của refresh token; mỗi lần refresh sẽ thu hồi token cũ. Logout thu hồi refresh token được gửi, còn access token đã phát vẫn dùng được tới lúc hết hạn.

## 5. Cách build, chạy và thử dự án

Cần **JDK 21, Docker và Docker Compose v2**; lần đầu cần mạng để tải Maven, thư viện và image. Từ thư mục gốc repo:

```bash
cd heartlink
./mvnw clean package -DskipTests
docker compose up -d --build
```

Maven tạo JAR trong `target/`. Dockerfile chép JAR đã build vào image có Java runtime, nên phải build JAR trước. Compose chạy hai container, chờ PostgreSQL sẵn sàng rồi khởi động app, lưu dữ liệu DB trong volume `postgres_data`.

Mở Swagger tại **http://localhost:8080/swagger-ui/index.html**. Sau khi app đã khởi động và tạo bảng, có thể nạp dữ liệu demo:

```bash
docker compose exec -T postgres psql -U postgres -d heartlink < seed/seed.sql
```

**Seed xóa dữ liệu hiện có rồi nạp lại** 8 tài khoản, các lượt quẹt, 4 match và 8 thông báo. Đăng nhập thử bằng `anna@example.com` / `123456`, sao chép `access_token` vào nút **Authorize** trên Swagger. Muốn demo like hai chiều từ đầu, đăng ký hai tài khoản mới rồi lần lượt like nhau, lấy ID match để chat và thử hủy.

Khi phát triển có thể chỉ chạy DB trong Docker rồi chạy app trong IDE hoặc bằng Maven:

```bash
docker compose up -d postgres
./mvnw spring-boot:run
```

App chạy trực tiếp kết nối `localhost:5432`; app trong Docker dùng profile `docker`, kết nối tới service `postgres:5432`. Database mặc định là `heartlink`, tài khoản `postgres` / `123456`. Hibernate tạo/cập nhật bảng khi app khởi động (`ddl-auto=update`). Trước khi triển khai thực tế cần thay thông tin mặc định, cấp `JWT_SECRET` riêng (ít nhất 32 byte) cho app và quản lý thay đổi schema bằng migration.

Lệnh thường dùng: `docker compose logs -f app` để xem log; `docker compose down` để dừng nhưng giữ dữ liệu. Thêm `-v` sẽ xóa cả volume dữ liệu.

## 6. Vấn đề dễ thấy và hướng Phase 2

Phase 2 tập trung giảm chi phí đọc, ghi và chờ khóa trong PostgreSQL khi dữ liệu và lưu lượng tăng. Các phần phía trên ghi lại mốc Phase 1 để đối chiếu.

### 6.1. Cải tiến đã triển khai

| Bài toán từ Phase 1 | Cách xử lý trong Phase 2 |
|---|---|
| **1. Tranh chấp khóa khi quẹt hồ sơ nổi tiếng.** Khóa hai dòng user khiến các lượt quẹt có chung một user phải chờ nhau. | Mặc định dùng advisory lock theo cặp trong transaction. A–B và B–A dùng chung khóa, còn A–B và A–C có thể xử lý song song. Dùng `heartlink.swipe.lock-strategy=row` để đối chứng với khóa dòng. `SwipeLockMetrics` đo thời gian lấy khóa từ phía ứng dụng, gồm cả chi phí gọi SQL. |
| **2. Chi phí gợi ý tăng theo lịch sử swipe.** Trang đầu phải xét và loại nhiều hồ sơ đã quẹt. | `GET /api/v1/recommendations` dùng `cursor` để lấy hồ sơ có ID lớn hơn và trả `next_cursor`. Projection chỉ đọc ID, tên và bio. Caffeine giữ tối đa 10.000 trang trong 30 giây, theo tài khoản, phiên bản cache, `limit` và `cursor`. Khi swipe commit, các lượt đọc tiếp theo dùng phiên bản cache mới. Lượt đọc cũ đang chạy chỉ có thể ghi vào phiên bản cũ. |
| **3. Swipe quá tải chiếm kết nối của các API khác.** | Semaphore giới hạn mặc định 6 request swipe đồng thời trên mỗi instance trước khi mượn kết nối database. Cấu hình bằng `heartlink.swipe.max-concurrent`. Khi hết suất, API trả `503 SWIPE_CAPACITY_REACHED`. Permit được giữ đến cuối request, kể cả khi chờ retry. |
| **4. Polling chat tạo nhiều lượt đọc lúc không có tin mới.** | Client mở `GET /api/v1/matches/{matchId}/messages/stream` để nhận `message.created` sau khi tin nhắn commit. Sau khi kết nối lại, dùng `GET /api/v1/matches/{matchId}/messages?after={lastSeenMessageId}` để lấy tin bị lỡ và khử trùng theo ID. Luồng SSE có heartbeat và lưu kết nối theo từng instance. |
| **5. Mất phản hồi khiến client chưa biết kết quả swipe.** | Client gửi `Idempotency-Key` ngay từ lần đầu. Cùng tài khoản, key, `target_id` và `action` thì API trả lại kết quả `201` gốc. Dùng cùng key với nội dung khác trả `409 IDEMPOTENCY_KEY_REUSED`. |
| **6. Tài khoản có token hợp lệ vẫn có thể gửi request quá dồn dập.** | Token bucket giới hạn theo tài khoản và thao tác trên mỗi instance. Swipe, Recommendation, gửi tin, đọc lịch sử chat và mở SSE có quota riêng. Vượt quota trả `429 RATE_LIMITED` kèm `Retry-After`. Giới hạn và cách cấu hình được mô tả trong tài liệu rate limit bên dưới. |
| **7. Danh sách match dùng `OFFSET` và đếm tổng ở mỗi trang.** | `GET /api/v1/matches/cursor?limit=20` lấy trang đầu theo `created_at` và ID giảm dần. Truyền `next_cursor` vào `cursor` để tải tiếp. `next_cursor: null` báo hết trang. API chỉ tính `total` khi gửi `include_total=true`. Truy vấn lấy tối đa `limit + 1` dòng từ mỗi phía của cặp rồi gộp theo thứ tự chung. Client đang dùng `GET /api/v1/matches` tiếp tục phân trang bằng `offset`. |
| **8. Refresh token hết hạn hoặc đã thu hồi tích tụ trong database.** | Tác vụ chạy mỗi phút theo UTC và xóa tối đa 500 token hết hạn cùng 500 token đã thu hồi từ ít nhất 7 ngày trước. Mỗi nhóm chạy trong transaction riêng. Dòng đang bị khóa được xét lại ở lượt sau. |

Có thể điều chỉnh tác vụ dọn token trong `application.properties`.

```properties
app.refresh-token-cleanup.retention-days=7
app.refresh-token-cleanup.batch-size=500
app.refresh-token-cleanup.cron=0 * * * * *
```

Đặt `app.refresh-token-cleanup.cron=-` để tắt lịch. Khi nâng cấp database, hai index cũ trên `matches` có thể vẫn tồn tại sau `ddl-auto=update`. Có thể gỡ chúng qua migration sau khi xác nhận hai index mới đã được tạo.

### 6.2. Cải tiến design pattern

**Health Endpoint Monitoring Pattern.** Spring Boot Actuator cung cấp `/actuator/health/liveness` và `/actuator/health/readiness` trên cổng quản trị mặc định `8081`. Liveness kiểm tra trạng thái tiến trình, readiness kiểm tra trạng thái sẵn sàng và kết nối database. Docker Compose dùng readiness làm healthcheck cho app. Ứng dụng bật graceful shutdown và đóng các luồng SSE khi nhận sự kiện đóng ứng dụng.

**Retry Pattern.** `SwipeFacade` gọi `SwipeService` qua Spring proxy với tối đa 3 lần thử, mỗi lần chạy trong transaction mới trên đường gọi HTTP. Các lỗi được thử lại gồm deadlock (`40P01`), hết thời gian chờ khóa (`55P03`) và serialization failure (`40001`). Khi hết lượt thử, API trả `503 SWIPE_BUSY` kèm `Retry-After`. Lỗi nghiệp vụ, vi phạm unique constraint và lỗi kết nối được truyền lên.

Chế độ khóa theo cặp áp dụng `heartlink.swipe.lock-timeout-ms=2000` cho transaction hiện tại. Backoff dùng jitter, với trần của khoảng chờ tăng theo cấp số nhân và bị giới hạn bởi cấu hình sau.

| Cấu hình | Mặc định |
|---|---:|
| `heartlink.swipe.retry.max-attempts` | 3 lần thử |
| `heartlink.swipe.retry.base-backoff-ms` | 50 ms |
| `heartlink.swipe.retry.max-backoff-ms` | 500 ms |

## 7. Tài liệu và notebook benchmark

- [Đặc tả API (OpenAPI)](heartlink/openapi.yaml).
- Thiết kế database: [v1.1](heartlink/docs/Database-v1.1.pdf), [v1.0](heartlink/docs/Database-v1.0.pdf).
- [Tài liệu đánh giá Phase 1 v1.0](heartlink/docs/Evaluation-Phase1-v1.0.pdf).
- [Notebook benchmark trên Kaggle](heartlink/benchmark/heartlink_kaggle_bench.ipynb).
- [Hướng dẫn chat và SSE](heartlink/docs/chat.md), [so sánh polling với SSE](heartlink/docs/chat-performance.md) và [cấu hình rate limit](heartlink/docs/rate-limits.md).

### 7.1. Tái lập kết quả trên Kaggle

Nhập file `heartlink_kaggle_bench.ipynb` vào Kaggle, bật Internet và dùng CPU. Đặt `BENCHMARK_PHASE = 1` để chạy commit Phase 1 `6703b4f` hoặc `BENCHMARK_PHASE = 2` để chạy commit Phase 2 `04608bd` dùng cho minh chứng S8/S9. Chạy mỗi phase trong một phiên Kaggle riêng để giữ kết quả theo đúng phiên bản.

| Mục báo cáo Phase 2 | Cải tiến trong mục 6.1 | Nguồn kiểm thử |
|---|---|---|
| 1.1. Idempotency Key | 5 | Kiểm thử replay và xung đột key trong [Phase1ApiTests](heartlink/src/test/java/com/example/heartlink/Phase1ApiTests.java). |
| 1.2. Recommendation | 2 | **S1**. So sánh hai truy vấn SQL có và không có điều kiện cursor. Đọc số đo HTTP cùng `err_pct`. Phase 1 chỉ đo HTTP ở chế độ baseline. |
| 1.3. Chat SSE | 4 | [Trình đo polling và SSE](heartlink/benchmark/chat_polling_sse.py). S7 trong notebook đo tải chat và polling. |
| 1.4. Giới hạn tần suất | 6 | [Cấu hình rate limit](heartlink/docs/rate-limits.md) và [kiểm thử mã 429, Retry-After](heartlink/src/test/java/com/example/heartlink/common/ratelimit/RateLimitInterceptorTests.java). |
| 2.1. Khóa swipe theo cặp | 1 | **S4**. Đo độ trễ, RPS và số tiến trình đang chờ khóa trên tải uniform và Zipf. |
| 2.2. Giới hạn swipe đồng thời | 3 | **S2**. `err_pct` là tỷ lệ request không thành công. File raw giữ HTTP status để kiểm tra số phản hồi 503. |
| 2.3. Phân trang danh sách match | 7 | **S8**. Đo SQL phân trang bằng OFFSET, cursor và câu COUNT riêng. |
| 2.4. Dọn refresh token | 8 | **S9**. Đếm số token bị xóa và còn lại sau từng lượt SQL với giới hạn 500 token mỗi nhóm. |

Hai design pattern trong mục 3 của báo cáo có thể đối chiếu qua [readiness healthcheck trong Docker Compose](heartlink/docker-compose.yml) và [kiểm thử HTTP khi hết lượt retry](heartlink/src/test/java/com/example/heartlink/Phase1ApiTests.java).

Để chỉ lấy minh chứng cho **mục 2.3 và 2.4**, đặt `BENCHMARK_PHASE = 2` rồi chạy **Cấu hình → Cài môi trường → Build và khởi động → Chuẩn bị S8/S9 → S8 → S9**. S8 và S9 dùng dữ liệu giả lập trong bảng tạm PostgreSQL.

Trong **Output → results → match-cursor-refresh-cleanup**, tải `figure-2-3-match-cursor.png` và `figure-2-4-refresh-cleanup.png`. Mỗi kịch bản có CSV, SQL, log PostgreSQL và JSON ghi commit, thời điểm chạy, phiên bản database và SHA-256 của SQL/CSV.
