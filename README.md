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
| `GET /api/v1/recommendations?limit=20` | Lấy hồ sơ chưa quẹt |
| `POST /api/v1/swipes` | Gửi `{ "target_id": 2, "action": "like" }` hoặc `pass` |
| `GET /api/v1/matches?limit=20&offset=0` | Xem các match đang hoạt động |
| `GET /api/v1/matches/cursor?limit=20` | Xem match theo cursor, gửi tiếp `cursor=next_cursor` để lấy trang sau |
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

Client mới có thể gọi `GET /api/v1/matches/cursor?limit=20` để xem danh sách match. Kết quả sắp theo `created_at` rồi `id` giảm dần. Truyền `next_cursor` của trang trước vào `cursor` khi tải tiếp. Giá trị `null` báo hết trang. Chỉ thêm `include_total=true` khi giao diện cần tổng số match đang hoạt động. API `GET /api/v1/matches` vẫn nhận `offset` và trả `total` cho client đang dùng cách phân trang cũ.

Access token mặc định sống 1 giờ, refresh token sống 7 ngày. Database chỉ lưu hash của refresh token. Mỗi lần refresh sẽ thu hồi token cũ. Logout thu hồi refresh token được gửi, còn access token đã phát vẫn dùng được tới lúc hết hạn.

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

Tác vụ dọn refresh token chạy mỗi phút theo UTC. Mỗi lần chạy xóa tối đa 500 token hết hạn và 500 token đã bị thu hồi từ ít nhất 7 ngày trước, mỗi nhóm có transaction riêng. Dòng đang bị khóa sẽ được xét lại ở lần chạy sau. Có thể cấu hình trong `application.properties`:

```properties
app.refresh-token-cleanup.retention-days=7
app.refresh-token-cleanup.batch-size=500
app.refresh-token-cleanup.cron=0 * * * * *
```

Đặt `app.refresh-token-cleanup.cron=-` để tắt lịch. Khi nâng cấp database hiện có, cấu hình development tạo thêm index cho phân trang và dọn token. Hai index cũ trên `matches` có thể vẫn tồn tại sau `ddl-auto=update` và có thể được gỡ qua migration sau khi xác nhận hai index mới đã được tạo.

## 6. Vấn đề dễ thấy và hướng Phase 2

**Ở đây, nhóm chú trọng một bài toán cụ thể: Tập trung vào việc khi lượng dữ liệu lớn, các hoạt động đọc ghi vào cơ sở dữ liệu diễn ra nhiều thì có gây ra hiện tượng chậm phản hồi hay không? Vì vậy nhóm đang chọn những công nghệ cụ thể gần gũi nhất, không làm bài toán bị phân rã thành các miền khác nhau, mà tập trung vào một khía cạnh duy nhất: Các thao tác vào cơ sở dữ liệu.**

**Khi A swipe B mà không khóa lại 2 dòng dữ liệu thì có thể xảy ra tình trạng khi A và B cùng swipe nhau trong 1 thời điểm, khi kiểm tra đối phương chưa thích lại => sai lệch dữ liệu, sẽ không bao giờ vào được bảng matches. Nhóm đang chọn solution dễ nhất và đơn giản nhất là khóa theo dòng của các user, chính vì vậy nên cũng sẽ gây ra hiện tượng phải chờ nhả khóa mới có thể thực hiện được tiếp**

**Các vấn đề đi sau là những vấn đề dễ thấy hơn, đọc để loại người đã thích, quá tải lượt swipe, nhiều tài nguyên cho chat, mất response hoặc là rate-limiting lượt quẹt**

Mục 1 bên dưới mô tả hiện trạng Phase 1. Phần khóa theo cặp đã được triển khai trong mã nguồn hiện tại, chọn bằng `heartlink.swipe.lock-strategy=pair` (mặc định); dùng `row` để chạy lại cơ chế Phase 1. Cả hai cách gọi service swipe đều mở transaction; lỗi lấy khóa được truyền lên để dừng thao tác. `SwipeLockMetrics` đo thời gian thực hiện lời gọi lấy khóa, gồm chi phí SQL và round trip; ở chế độ `pair`, không tính hai truy vấn đọc user sau đó. Đây không phải số đo thuần thời gian chờ khóa bên trong PostgreSQL. Cần benchmark trên cùng dữ liệu và cấu hình trước khi kết luận mức cải thiện.

Mục 5 cũng đã được triển khai theo hợp đồng retry ở phần API: lưu key theo tài khoản, ràng buộc với `target_id`/`action`, và giữ kết quả gốc. Khóa theo cặp xử lý các retry đồng thời cho cùng hồ sơ; unique constraint trên key chặn việc hai request ở hai cặp khác nhau cùng chiếm một key. Các mục trong bảng dưới đây tiếp tục mô tả hạn chế của Phase 1.

Mục 7 đã có API đọc match theo cursor. Truy vấn lấy tối đa `limit + 1` bản ghi từ mỗi phía của cặp rồi gộp theo thứ tự chung. Mục 8 đã có tác vụ dọn `refresh_tokens` theo batch, giới hạn số dòng xóa mỗi lần chạy như cấu hình ở trên.

| Hiện trạng Phase 1 | Hướng cải tiến cần xem xét |
|---|---|
| **1. Hồ sơ nổi tiếng có thể làm chậm trải nghiệm ghép đôi.** Ví dụ A được rất nhiều người cùng bấm thích. Mỗi lượt quẹt phải khóa cả dòng người gửi và người nhận, nên các request cùng liên quan A phải chờ nhau. Nếu A cũng bấm thích lại B trong lúc đó, request của A cũng có thể phải chờ: hai người đã bấm thích nhưng chưa thấy match và thông báo ngay, làm trải nghiệm thiếu tức thời. SSE chỉ gửi thông báo sau khi match đã được tạo và lưu thành công. | Cân nhắc khóa theo cặp để A–B và A–C xử lý song song, còn A–B và B–A vẫn dùng chung khóa. Cần kiểm tra tính đúng khi like đồng thời và đo riêng thời gian chờ khóa trước khi quyết định cải tiến. |
| **2. Quẹt càng nhiều, lấy gợi ý càng chậm.** Ví dụ B đã quẹt 20.000 hồ sơ đầu tiên. Khi B mở app để xem tiếp, truy vấn hiện tại vẫn xét từ đầu danh sách, loại các hồ sơ đã quẹt rồi mới lấy đủ 20 hồ sơ chưa xem. Lịch sử càng dài thì phần phải bỏ qua càng lớn. | Tối ưu cách lấy hồ sơ chưa xem để giảm việc duyệt lại dữ liệu đã quẹt: kiểm tra index/truy vấn, dùng cursor để tiếp tục từ vị trí đã xem, và cân nhắc bộ nhớ đệm nếu cần. So sánh thời gian truy vấn theo độ dài lịch sử và bảo đảm không gợi ý lại hồ sơ đã quẹt. |
| **3. Swipe quá tải có thể làm chậm chức năng khác.** Các chức năng đang dùng chung pool kết nối database. Ví dụ nhiều lượt swipe chờ khóa chiếm hết các kết nối, một người khác chỉ muốn đọc tin nhắn cũng phải chờ có kết nối trống, dù không liên quan đến hồ sơ đang được quẹt. Đây là rủi ro cần đo thêm khi chạy nhiều chức năng cùng lúc. | Phân bổ và giới hạn tài nguyên giữa các nhóm chức năng để swipe không chiếm hết phần phục vụ chat hoặc đọc hồ sơ, giảm ảnh hưởng lan sang người dùng khác. |
| **4. Chat tạo tải thừa khi không có tin mới.** Hiện backend chưa đẩy tin chat mới xuống client. Nếu client gọi lại API định kỳ để cập nhật cuộc trò chuyện, mỗi lần vẫn truy vấn và trả các tin gần nhất dù không ai nhắn thêm. Càng nhiều người mở chat thì càng nhiều request chỉ tải lại dữ liệu cũ. | Cải thiện cách cập nhật tin nhắn để giảm các lần gọi API và đọc database không cần thiết, đồng thời giúp người nhận thấy tin mới sớm hơn. Có thể đẩy tin mới qua kênh SSE hiện có (kết hợp pub/sub nếu chạy nhiều instance), hoặc giữ polling nhưng dùng ETag/304 Not Modified. |
| **5. Mất phản hồi khiến người dùng không biết lượt thích đã thành công chưa.** Ví dụ B thích A, server đã lưu và tạo match nhưng phản hồi bị mất do mạng. Khi B gửi lại, Phase 1 trả `409 ALREADY_SWIPED` thay vì kết quả trước đó. Dữ liệu không bị tạo trùng nhưng client chưa nhận lại được kết quả thành công. | Cải thiện việc xử lý yêu cầu gửi lại khi mạng chập chờn, để người dùng nhận được kết quả lượt thích đã thực hiện mà không tạo thêm swipe hoặc match trùng, hoặc có thể sử dụng các idempotent endpoint/ idempotent key. |
| **6. Chưa giới hạn tần suất để hạn chế spam/bot.** Ví dụ một tài khoản dùng bot để quẹt hàng nghìn hồ sơ hoặc gửi tin liên tục, làm tăng tải và ảnh hưởng người dùng khác. Phase 1 có JWT để xác định tài khoản nhưng chưa giới hạn số lần gọi API; bot có token hợp lệ vẫn gửi được request liên tục. | Bổ sung cơ chế hạn chế các thao tác quá dồn dập để giảm spam, bảo vệ tài nguyên hệ thống và tránh ảnh hưởng người dùng khác. Có thể giới hạn theo từng thao tác và từng user (ví dụ token bucket), trả 429 kèm Retry-After, đặt hạn mức swipe, và bổ sung phát hiện bot theo tín hiệu hành vi. |
| **7. Xem danh sách match ở trang sâu có thể chậm dù mỗi trang chỉ trả ít kết quả.** `GET /api/v1/matches` hiện phân trang bằng `offset` và chạy thêm truy vấn `COUNT` để trả `total` trong mỗi lần gọi. Ví dụ một tài khoản có nhiều match mở trang `offset=10000&limit=20`: database vẫn phải xử lý phần kết quả bị bỏ qua trước khi lấy 20 match tiếp theo, đồng thời đếm lại toàn bộ match đang hoạt động. Index hiện có chưa loại bỏ được bản chất chi phí này của `OFFSET` ([PostgreSQL 16](https://www.postgresql.org/docs/16/queries-limit.html)). | Cân nhắc phân trang bằng cursor theo đúng thứ tự hiện tại `(created_at DESC, id DESC)`, lấy `limit + 1` bản ghi để xác định còn trang tiếp theo, và chỉ tính `total` khi client thực sự cần. Dựa vào execution plan để điều chỉnh các index hiện có theo hai phía `user_a_id`/`user_b_id`, trạng thái và thứ tự phân trang. Khi đổi API, cần mô tả rõ `next_cursor` và cách yêu cầu tổng số. Đo p95, thời gian SQL và số block truy cập theo các mức offset trên cùng dữ liệu; kiểm tra thứ tự ổn định và không lặp match khi có bản ghi mới. |
| **8. Refresh token hết hạn hoặc đã thu hồi vẫn tích tụ trong database.** Mỗi lần đăng nhập hoặc refresh đều tạo một dòng `refresh_tokens`; refresh và logout chỉ cập nhật `revoked_at`, chưa có tác vụ dọn dữ liệu cũ. Ví dụ người dùng hoạt động lâu ngày tạo nhiều token nhưng chỉ một phần còn dùng được. Các dòng không còn giá trị xác thực vẫn chiếm dung lượng bảng và index; khi tích tụ lớn, chi phí I/O và bảo trì có thể tăng, cần đo để xác định mức ảnh hưởng. | Bổ sung tác vụ định kỳ dọn token đã hết hạn hoặc đã thu hồi sau thời hạn lưu trữ được quy định, xóa theo từng batch nhỏ và commit riêng để hạn chế transaction kéo dài và tải ghi đột biến. Kiểm tra execution plan để chọn index phục vụ điều kiện dọn; theo dõi autovacuum để thu hồi không gian các phiên bản dòng đã xóa ([PostgreSQL 16](https://www.postgresql.org/docs/16/routine-vacuuming.html)). So sánh dung lượng bảng/index, số dòng tồn đọng và p95 của login/refresh khi chạy tải cùng tác vụ dọn. Kiểm tra không xóa token còn hiệu lực và không ảnh hưởng tính dùng một lần của refresh. Phạm vi dọn là `refresh_tokens`; giữ nguyên swipe và idempotency key đang có hợp đồng lưu lâu dài. |

## 7. Tài liệu và notebook benchmark

- [Đặc tả API (OpenAPI)](heartlink/openapi.yaml).
- Thiết kế database: [v1.1](heartlink/docs/Database-v1.1.pdf), [v1.0](heartlink/docs/Database-v1.0.pdf).
- [Tài liệu đánh giá Phase 1 v1.0](heartlink/docs/Evaluation-Phase1-v1.0.pdf).
- [Notebook benchmark trên Kaggle](heartlink/benchmark/heartlink_kaggle_bench.ipynb).
