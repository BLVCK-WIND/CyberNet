package com.cybernet.internet_cafe_management.controller;

import com.cybernet.internet_cafe_management.dto.response.FileUploadResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Tag(name = "File & Asset Management", description = "API tải lên hình ảnh")
@RestController
@RequestMapping("/api/files")
public class FileUploadController {

    private static final Map<String, String> IMAGE_EXTENSIONS = Map.of(
            "jpeg", "jpg", "png", "png", "webp", "webp", "gif", "gif"
    );
    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;
    private static final long MAX_IMAGE_PIXELS = 16_000_000;
    private static final String INVALID_IMAGE = "Định dạng tệp không hợp lệ! Chỉ chấp nhận ảnh JPG, PNG, WEBP, GIF.";
    private final Path uploadDir;

    public FileUploadController(@Value("${app.upload-directory}") String uploadDir) {
        this.uploadDir = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    /**
     * Tải lên hình ảnh (Món ăn, Avatar, Receipt)
     */
    @Operation(summary = "Tải lên tệp hình ảnh", description = "Tải ảnh JPG, PNG, WEBP hoặc GIF, tối đa 5MB và 16 megapixel. Yêu cầu quyền ADMIN hoặc STAFF.")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN', 'STAFF')")
    public ResponseEntity<FileUploadResponse> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "folder", defaultValue = "general") String folder) {

        if (file.isEmpty()) {
            throw new IllegalArgumentException("Tệp tải lên không được rỗng!");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("Kích thước tệp vượt quá giới hạn 5MB!");
        }

        String safeFolder = folder.replaceAll("[^a-zA-Z0-9_-]", "");
        if (safeFolder.isBlank()) {
            safeFolder = "general";
        }
        if (safeFolder.length() > 64) {
            throw new IllegalArgumentException("Tên thư mục tải lên quá dài.");
        }

        try {
            byte[] bytes = file.getBytes();
            String format = decodeImage(bytes);
            String contentType = "image/" + format;
            if (!contentType.equalsIgnoreCase(file.getContentType())) {
                throw new IllegalArgumentException(INVALID_IMAGE);
            }
            Path targetDir = Files.createDirectories(uploadDir.resolve(safeFolder));
            String uniqueFileName = UUID.randomUUID() + "." + IMAGE_EXTENSIONS.get(format);
            Files.write(targetDir.resolve(uniqueFileName), bytes, StandardOpenOption.CREATE_NEW);
            String fileUrl = "/uploads/" + safeFolder + "/" + uniqueFileName;
            log.info("Uploaded image: {}", fileUrl);

            FileUploadResponse response = FileUploadResponse.builder()
                    .fileName(uniqueFileName)
                    .fileUrl(fileUrl)
                    .contentType(contentType)
                    .size(bytes.length)
                    .build();

            return new ResponseEntity<>(response, HttpStatus.CREATED);
        } catch (IOException ex) {
            log.error("Lỗi khi lưu trữ tệp tải lên: {}", ex.getMessage(), ex);
            throw new java.io.UncheckedIOException("Không thể lưu trữ tệp lên máy chủ!", ex);
        }
    }

    private static String decodeImage(byte[] bytes) {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException(INVALID_IMAGE);
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!IMAGE_EXTENSIONS.containsKey(format)) {
                    throw new IllegalArgumentException(INVALID_IMAGE);
                }
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IllegalArgumentException("Ảnh vượt quá giới hạn 16 megapixel.");
                }
                reader.read(0).flush();
                return format;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IndexOutOfBoundsException ex) {
            throw new IllegalArgumentException(INVALID_IMAGE, ex);
        }
    }
}
