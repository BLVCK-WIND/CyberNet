package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Order;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.OrderRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

@SpringBootTest(properties = {
        "payments.vietqr.bank-id=TESTBANK",
        "payments.vietqr.account-no=STAGING001",
        "payments.vietqr.account-name=CyberNet QA",
        "app.upload-directory=target/upload-integration-test"
})
public class Phase6SearchAndFileUploadIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private TimePurchaseRepository timePurchaseRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private RateLimitingFilter rateLimitingFilter;

    private String adminToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        rateLimitingFilter.clearLimits();
        ReflectionTestUtils.setField(rateLimitingFilter, "authLimit", 500);

        Account admin = accountRepository.findByPhone("0901111111").orElseGet(() -> {
            Account newAdmin = new Account();
            newAdmin.setPhone("0901111111");
            newAdmin.setName("Admin Root");
            newAdmin.setPasswordHash(passwordEncoder.encode("admin123"));
            newAdmin.setRole(Account.Role.ADMIN);
            return accountRepository.save(newAdmin);
        });
        adminToken = jwtService.generateAccessToken(admin);
    }

    @Test
    @DisplayName("TC-SPEC-1: Tìm kiếm máy tính theo từ khóa (keyword=VIP) -> Trả về đúng máy VIP")
    void testSearchComputers_ByKeyword() throws Exception {
        mockMvc.perform(get("/api/computers")
                        .param("keyword", "VIP")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.pageNumber").value(0));
    }

    @Test
    @DisplayName("TC-SPEC-2: Tìm kiếm đơn hàng nâng cao (GET /api/orders/search) -> 200 OK")
    void testSearchOrders_AdvancedFilter() throws Exception {
        mockMvc.perform(get("/api/orders/search")
                        .param("status", "CONFIRMED")
                        .param("paymentMethod", "CASH")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
    }

    @Test
    @DisplayName("TC-FILE-1: Tải lên hình ảnh món ăn hợp lệ -> 201 CREATED kèm URL")
    void testUploadFile_ValidImage_ShouldSucceed() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        MockMultipartFile mockFile = new MockMultipartFile(
                "file",
                "food_sample.dat",
                "image/png",
                bytes.toByteArray()
        );

        var result = mockMvc.perform(multipart("/api/files/upload")
                        .file(mockFile)
                        .param("folder", "items")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileUrl").value(endsWith(".png")))
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andReturn();
        String assetUrl = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.fileUrl");
        try {
            mockMvc.perform(get(assetUrl))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("image/png"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(content().bytes(bytes.toByteArray()));
        } finally {
            Files.deleteIfExists(Path.of("target/upload-integration-test", assetUrl.substring("/uploads/".length())));
        }
    }

    @Test
    @DisplayName("TC-FILE-2: Tải lên tệp không phải ảnh -> 400 Bad Request từ chối")
    void testUploadFile_InvalidType_ShouldFail() throws Exception {
        MockMultipartFile mockFile = new MockMultipartFile(
                "file",
                "hack.sh",
                "text/plain",
                "echo 'hello'".getBytes()
        );

        mockMvc.perform(multipart("/api/files/upload")
                        .file(mockFile)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Định dạng tệp không hợp lệ! Chỉ chấp nhận ảnh JPG, PNG, WEBP, GIF."));
    }

    @Test
    void rejectsBytesThatCannotBeDecodedAsAnImage() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "image.png", "image/png", new byte[]{1, 2, 3});
        mockMvc.perform(multipart("/api/files/upload").file(file)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publicUploadsServeOnlyImageExtensions() throws Exception {
        Path directory = Files.createDirectories(Path.of("target/upload-integration-test"));
        Path file = Files.writeString(directory.resolve(UUID.randomUUID() + ".txt"), "old upload");
        try {
            mockMvc.perform(get("/uploads/" + file.getFileName())).andExpect(status().isNotFound());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void orderVietQrUsesPersistedMoneyAndConfiguredMerchant() throws Exception {
        Account owner = createCustomer("0994000001");
        Account other = createCustomer("0994000002");
        Order order = new Order();
        order.setAccount(owner);
        order.setPaymentMethod(Order.PaymentMethod.QR);
        order.setTotalAmount(new BigDecimal("25000.00"));
        order = orderRepository.save(order);
        String path = "/api/orders/" + order.getId() + "/vietqr";

        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("Authorization", bearer(other)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path).header("Authorization", bearer(owner))
                        .param("amount", "5").param("accountNo", "IGNORED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrUrl").value(containsString("TESTBANK-STAGING001-compact2.svg?amount=25000")))
                .andExpect(jsonPath("$.amount").value("25000"))
                .andExpect(jsonPath("$.content").value("ORDER CYBERNET " + order.getId()));

        order.setStatus(Order.Status.WAITING_CONFIRMATION);
        orderRepository.save(order);
        mockMvc.perform(get(path).header("Authorization", bearer(owner)))
                .andExpect(status().isConflict());
    }

    @Test
    void timePurchaseVietQrRequiresStaffAndPendingQrPayment() throws Exception {
        Account customer = createCustomer("0994000003");
        TimePurchase purchase = new TimePurchase();
        purchase.setAccount(customer);
        purchase.setPaymentMethod(TimePurchase.PaymentMethod.QR);
        purchase.setAmount(new BigDecimal("10000.00"));
        purchase.setMinutes(60);
        purchase = timePurchaseRepository.save(purchase);
        String path = "/api/time-purchases/" + purchase.getId() + "/vietqr";

        mockMvc.perform(get(path).header("Authorization", bearer(customer)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("10000"))
                .andExpect(jsonPath("$.content").value("NAP GIO " + purchase.getId()));

        purchase.setPaymentMethod(TimePurchase.PaymentMethod.CASH);
        timePurchaseRepository.save(purchase);
        mockMvc.perform(get(path).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict());
    }

    private Account createCustomer(String phone) {
        Account account = new Account();
        account.setPhone(phone);
        account.setName("Khách thử QR");
        account.setPasswordHash(passwordEncoder.encode("test-only-password"));
        return accountRepository.save(account);
    }

    private String bearer(Account account) {
        return "Bearer " + jwtService.generateAccessToken(account);
    }
}
