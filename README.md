# Tải Video (app Android riêng của Logan)
- APK: TaiVideo-1.0.apk (arm64). Mã nguồn: src/ (Kotlin, ~350 dòng tự viết).
- Lõi: io.github.junkfood02.youtubedl-android 0.18.1 (library + ffmpeg) từ Maven Central, cùng lõi Seal dùng; yt-dlp tự cập nhật từ github.com/yt-dlp (kênh stable) mỗi 24h và khi tải lỗi.
- Ký bằng release.jks (mật khẩu ở keystore-pass.txt). GIỮ file này: bản cập nhật sau phải ký cùng khoá mới cài đè được.
- Build: ANDROID_HOME=... TV_KEYSTORE=release.jks TV_PASS=... gradle assembleRelease (Gradle 8.11.1, AGP 8.7.3, JDK 17+).
- Đã thử trên máy ảo Android 11: chia sẻ link → tải → Download/DaKhuc → thông báo có nút Gửi. Chưa thử YouTube thật (máy chủ Claude bị chặn), phải thử trên điện thoại.
- v1.2 (2026-12-06): bảng chọn độ phân giải + dung lượng ước tính (ShareActivity), "Chỉ âm thanh" (m4a). Link gốc ẩn trong file: thẻ `comment` và `purl` = webpage_url (đọc: `ffprobe -v error -show_entries format_tags=comment -of csv=p=0 FILE`). Tên file: "Tiêu đề [ID].mp4" → https://youtu.be/ID.
- v1.3 (2026-12-06): tự cập nhật app (đọc apk/version.json trên kho, tải APK, mở trình cài; cần kho công khai), lịch nền WorkManager cập nhật yt-dlp nightly mỗi ngày + khoá không cho tải khi đang cập nhật (như Seal 1.12.1), Instagram ảnh/reel/album qua Chia sẻ (yt-dlp --ignore-no-formats-error --write-thumbnail; ảnh = thumbnail lớn nhất).
- v1.4: lịch nền còn báo thông báo khi có bản app mới (bấm là tải + cài).
- Phát hành bản mới: tăng versionCode, build, chép APK vào apk/, sửa apk/version.json, đẩy lên main.
