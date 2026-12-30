package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.CreateAccountRequest;
import com.cybernet.internet_cafe_management.dto.request.RegisterCustomerWithDepositRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.service.ReportService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static com.cybernet.internet_cafe_management.config.CafeTimeZoneInitializer.CAFE_ZONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// VietQR thử, giống BillingEdgeCasesIntegrationTest: phiếu nạp QR lúc đăng ký phải tạo được mã.
@SpringBootTest(properties = {"payments.vietqr.bank-id=TESTBANK", "payments.vietqr.account-no=STAGING001"})
public class CustomerRegistrationWithDepositIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TimePurchaseRepository timePurchaseRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ReportService reportService;

    private String staffToken;
    private Account staff;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        staff = accountRepository.findByPhone("0902222222").orElseGet(() -> {
            Account newStaff = new Account();
            newStaff.setPhone("0902222222");
            newStaff.setName("Staff Test");
            newStaff.setPasswordHash(passwordEncoder.encode("staff123"));
            newStaff.setRole(Account.Role.STAFF);
            return accountRepository.save(newStaff);
        });
        staffToken = jwtService.generateAccessToken(staff);
    }

    @Test
    @DisplayName("TC-REG-1: Đăng ký hội viên thành công với tiền nạp 50.000đ và mật khẩu riêng")
    @Transactional
    void testRegisterCustomer_Success_WithCustomPassword() throws Exception {
        String testPhone = "0981999888";
        // Dọn dẹp nếu tồn tại
        accountRepository.findByPhone(testPhone).ifPresent(accountRepository::delete);

        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone(testPhone)
                .name("Trần Tuấn Khôi")
                .password("vipgamer99")
                .initialDeposit(BigDecimal.valueOf(50000))
                .paymentMethod(TimePurchase.PaymentMethod.CASH)
                .build();

        mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.account.phone").value(testPhone))
                .andExpect(jsonPath("$.account.name").value("Trần Tuấn Khôi"))
                .andExpect(jsonPath("$.account.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.account.remainingMinutes").value(300)) // 50.000 / 10.000 * 60 = 300p
                .andExpect(jsonPath("$.initialPurchase.amount").value(50000))
                .andExpect(jsonPath("$.initialPurchase.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.initialPurchase.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.initialPassword").value("vipgamer99"));

        Account created = accountRepository.findByPhone(testPhone).orElseThrow();
        assertThat(passwordEncoder.matches("vipgamer99", created.getPasswordHash())).isTrue();
        assertThat(created.getRemainingMinutes()).isEqualTo(300);
        assertThat(created.getRole()).isEqualTo(Account.Role.CUSTOMER);
    }

    @Test
    @DisplayName("TC-REG-2: Mật khẩu mặc định (4 số cuối của SĐT); nạp QR chưa cộng giờ, phiếu chờ thu ngân xác nhận")
    @Transactional
    void testRegisterCustomer_Success_WithDefaultPassword_Last4Digits() throws Exception {
        String testPhone = "0977881234";
        accountRepository.findByPhone(testPhone).ifPresent(accountRepository::delete);

        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone(testPhone)
                .name("Nguyễn Văn Mặc Định")
                .password("") // Rỗng -> Tự động lấy 4 số cuối là '1234'
                .initialDeposit(BigDecimal.valueOf(20000))
                .paymentMethod(TimePurchase.PaymentMethod.QR)
                .build();

        mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.account.phone").value(testPhone))
                // QR: chưa ai kiểm tiền về, nên tài khoản chưa có phút nào. 120 phút (20.000 / 10.000 * 60) chỉ nằm trên phiếu.
                .andExpect(jsonPath("$.account.remainingMinutes").value(0))
                .andExpect(jsonPath("$.initialPassword").value("1234"))
                .andExpect(jsonPath("$.initialPurchase.minutes").value(120))
                .andExpect(jsonPath("$.initialPurchase.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.initialPurchase.confirmedByStaffId").value(nullValue()))
                .andExpect(jsonPath("$.initialPurchase.confirmedAt").value(nullValue()));

        Account created = accountRepository.findByPhone(testPhone).orElseThrow();
        assertThat(passwordEncoder.matches("1234", created.getPasswordHash())).isTrue();
        assertThat(created.getRemainingMinutes()).isZero();
    }

    @Test
    @DisplayName("TC-REG-8: Nạp QR lúc đăng ký có mã VietQR; chỉ cộng giờ khi thu ngân xác nhận, xác nhận lần 2 bị từ chối")
    @Transactional
    void qrDepositIsCreditedOnlyWhenStaffConfirmsTheTransfer() throws Exception {
        JsonNode registration = registerWithQr(uniquePhone(), 20000);
        long accountId = registration.at("/account/id").asLong();
        long purchaseId = registration.at("/initialPurchase/id").asLong();
        assertThat(registration.at("/account/remainingMinutes").asInt()).as("minutes before payment").isZero();

        mockMvc.perform(get("/api/time-purchases/{id}/vietqr", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("20000"))
                .andExpect(jsonPath("$.content").value("NAP GIO " + purchaseId));

        mockMvc.perform(patch("/api/time-purchases/{id}/confirm", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.minutes").value(120))
                .andExpect(jsonPath("$.confirmedByStaffId").value(staff.getId()))
                .andExpect(jsonPath("$.confirmedAt").isNotEmpty());
        assertThat(accountRepository.findById(accountId).orElseThrow().getRemainingMinutes()).isEqualTo(120);

        mockMvc.perform(patch("/api/time-purchases/{id}/confirm", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isBadRequest());
        assertThat(accountRepository.findById(accountId).orElseThrow().getRemainingMinutes()).isEqualTo(120);
    }

    @Test
    @DisplayName("TC-REG-9: Khách bỏ ngang: hủy phiếu nạp QR, tài khoản vẫn giữ với 0 phút và phiếu không xác nhận lại được")
    @Transactional
    void abandonedQrDepositIsCancelledAndTheAccountIsKept() throws Exception {
        String testPhone = uniquePhone();
        long purchaseId = registerWithQr(testPhone, 20000).at("/initialPurchase/id").asLong();

        mockMvc.perform(patch("/api/time-purchases/{id}/cancel", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Account kept = accountRepository.findByPhone(testPhone).orElseThrow();
        assertThat(kept.getRole()).isEqualTo(Account.Role.CUSTOMER);
        assertThat(kept.getRemainingMinutes()).isZero();

        mockMvc.perform(patch("/api/time-purchases/{id}/confirm", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isBadRequest());
        assertThat(accountRepository.findByPhone(testPhone).orElseThrow().getRemainingMinutes()).isZero();
    }

    @Test
    @DisplayName("TC-REG-10: Doanh thu QR của phiếu nạp lúc đăng ký chỉ được ghi khi thu ngân xác nhận")
    @Transactional
    void qrDepositRevenueIsRecordedOnlyAfterConfirmation() throws Exception {
        LocalDate start = LocalDate.now(CAFE_ZONE).minusDays(1);
        LocalDate end = start.plusDays(2);
        BigDecimal baseline = reportService.getRevenueSummary(start, end).getQrRevenue();

        long purchaseId = registerWithQr(uniquePhone(), 20000).at("/initialPurchase/id").asLong();
        assertThat(reportService.getRevenueSummary(start, end).getQrRevenue())
                .as("QR revenue before the transfer is confirmed").isEqualByComparingTo(baseline);

        mockMvc.perform(patch("/api/time-purchases/{id}/confirm", purchaseId)
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk());
        assertThat(reportService.getRevenueSummary(start, end).getQrRevenue())
                .as("QR revenue after confirmation").isEqualByComparingTo(baseline.add(BigDecimal.valueOf(20000)));
    }

    // Cùng số tiền phải ra cùng số phút như phiếu nạp giờ: 10.250đ = 61,5 phút, làm tròn thành 62.
    @ParameterizedTest(name = "TC-REG-11: Đăng ký nạp 10.250đ bằng {0} được 62 phút")
    @EnumSource(TimePurchase.PaymentMethod.class)
    void testRegisterCustomer_RoundsMinutesHalfUp(TimePurchase.PaymentMethod method) throws Exception {
        String phone = "09" + java.util.concurrent.ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
        JsonNode registration = register(phone, 10250, method);

        assertThat(registration.at("/initialPurchase/minutes").asInt()).as("purchase minutes").isEqualTo(62);
        if (method == TimePurchase.PaymentMethod.QR) {
            assertThat(registration.at("/account/remainingMinutes").asInt()).as("minutes before payment").isZero();
            mockMvc.perform(patch("/api/time-purchases/{id}/confirm", registration.at("/initialPurchase/id").asLong())
                            .header("Authorization", "Bearer " + staffToken))
                    .andExpect(status().isOk());
        }
        assertThat(accountRepository.findByPhone(phone).orElseThrow().getRemainingMinutes())
                .as("credited minutes").isEqualTo(62);
    }

    private JsonNode registerWithQr(String phone, long deposit) throws Exception {
        return register(phone, deposit, TimePurchase.PaymentMethod.QR);
    }

    private JsonNode register(String phone, long deposit, TimePurchase.PaymentMethod method) throws Exception {
        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone(phone)
                .name("Khách Nạp QR")
                .initialDeposit(BigDecimal.valueOf(deposit))
                .paymentMethod(method)
                .build();
        MvcResult result = mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("TC-REG-3: Đăng ký thất bại khi số tiền nạp ban đầu nhỏ hơn 10.000đ -> 400 Bad Request")
    void testRegisterCustomer_Fails_WhenDepositLessThan10000() throws Exception {
        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone("0912333444")
                .name("Khách Thiếu Tiền")
                .initialDeposit(BigDecimal.valueOf(5000)) // < 10.000đ
                .paymentMethod(TimePurchase.PaymentMethod.CASH)
                .build();

        mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    @DisplayName("TC-REG-4: Đăng ký thất bại khi số điện thoại trùng lặp -> 400 Bad Request")
    void testRegisterCustomer_Fails_WhenDuplicatePhone() throws Exception {
        // Sử dụng SĐT staff đang có sẵn
        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone(staff.getPhone())
                .name("Khách Trùng SĐT")
                .initialDeposit(BigDecimal.valueOf(10000))
                .paymentMethod(TimePurchase.PaymentMethod.CASH)
                .build();

        mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Số điện thoại này đã được đăng ký trong hệ thống!"));
    }

    @Test
    @DisplayName("TC-REG-6: Tiền nạp lần đầu có phần lẻ bị từ chối 400, không lưu tài khoản và phiếu nạp")
    void testRegisterCustomer_Fails_WhenDepositHasFraction() throws Exception {
        for (TimePurchase.PaymentMethod method : TimePurchase.PaymentMethod.values()) {
            String testPhone = uniquePhone();
            long purchasesBefore = timePurchaseRepository.count();
            RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                    .phone(testPhone)
                    .name("Khách Nạp Lẻ")
                    .initialDeposit(new BigDecimal("10000.50"))
                    .paymentMethod(method)
                    .build();

            mockMvc.perform(post("/api/accounts/register-with-deposit")
                            .header("Authorization", "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

            assertThat(accountRepository.findByPhone(testPhone)).as("account saved for %s", method).isEmpty();
            assertThat(timePurchaseRepository.count()).as("purchase saved for %s", method).isEqualTo(purchasesBefore);
        }
    }

    @Test
    @DisplayName("TC-REG-7: Số nguyên viết kèm số 0 thập phân (50000.00) vẫn hợp lệ")
    @Transactional
    void testRegisterCustomer_AcceptsWholeDepositWithTrailingZeros() throws Exception {
        String testPhone = uniquePhone();
        RegisterCustomerWithDepositRequest request = RegisterCustomerWithDepositRequest.builder()
                .phone(testPhone)
                .name("Khách Nạp Chẵn")
                .initialDeposit(new BigDecimal("50000.00"))
                .paymentMethod(TimePurchase.PaymentMethod.CASH)
                .build();

        mockMvc.perform(post("/api/accounts/register-with-deposit")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.account.remainingMinutes").value(300))
                .andExpect(jsonPath("$.initialPurchase.amount").value(50000));
    }

    private static String uniquePhone() {
        return "09" + String.format("%08d", Math.floorMod(java.util.UUID.randomUUID().getMostSignificantBits(), 100_000_000L));
    }

    @Test
    @DisplayName("TC-REG-5: Chống leo thang đặc quyền (Anti-Privilege Escalation): Staff tạo tài khoản thì luôn bị ép về CUSTOMER")
    @Transactional
    void testStaffRole_CannotCreateAdminAccount_ForcedToCustomer() throws Exception {
        String testPhone = "0944556677";
        accountRepository.findByPhone(testPhone).ifPresent(accountRepository::delete);

        CreateAccountRequest request = new CreateAccountRequest();
        request.setPhone(testPhone);
        request.setName("Hacker Thử Tạo Admin");
        request.setPassword("adminpass99");
        request.setRole(Account.Role.ADMIN); // Staff cố tình gửi role ADMIN

        mockMvc.perform(post("/api/accounts")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER")); // Backend tự động hạ về CUSTOMER
    }
}
