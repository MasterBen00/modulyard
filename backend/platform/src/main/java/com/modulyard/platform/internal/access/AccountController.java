package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@RestController
class AccountController {

    record SignUp(@NotBlank(message = "Enter your name.") @Size(max = 120, message = "Use at most 120 characters.") String name,
            @NotBlank(message = "Enter your email.") @Email(message = "Enter a complete email address.") @Size(max = 254, message = "This email is too long.") String email,
            @NotNull(message = "Choose a password.") String password,
            @NotBlank(message = "Enter a company name.") @Size(max = 160, message = "Use at most 160 characters.") String companyName,
            @NotBlank(message = "Choose a country.") String countryCode,
            @NotBlank(message = "Choose a currency.") String currencyCode, String timeZone) {}
    record SignIn(@NotBlank(message = "Enter your email.") String email, @NotBlank(message = "Enter your password.") String password) {}
    record Code(@NotBlank(message = "Enter the code.") String code) {}
    record Password(@NotBlank(message = "Enter your password.") String password) {}
    record NewPassword(@NotBlank(message = "Enter your current password.") String password, @NotNull(message = "Choose a new password.") String next) {}
    record EmailOnly(@NotBlank(message = "Enter your email.") String email) {}
    record Token(@NotBlank String token) {}
    record Reset(@NotBlank String token, @NotNull(message = "Choose a password.") String password) {}
    record Accept(@NotBlank String token, String name, String password) {}
    record NewCompany(@NotBlank(message = "Enter a company name.") @Size(max = 160, message = "Use at most 160 characters.") String companyName,
            @NotBlank String countryCode, @NotBlank String currencyCode, String timeZone) {}
    record ChooseCompany(@NotNull UUID companyId) {}
    record CompanySettings(@NotBlank(message = "Enter a company name.") @Size(max = 160, message = "Use at most 160 characters.") String name,
            @NotBlank String countryCode, @NotBlank String currencyCode, @NotBlank String timeZone,
            @Pattern(regexp = "standard|south_asian") @NotNull String numberFormat,
            @Pattern(regexp = "d MMM yyyy|dd/MM/yyyy|MM/dd/yyyy|yyyy-MM-dd") @NotNull String dateFormat,
            @Min(1) @Max(12) int financialYearMonth,
            @Pattern(regexp = "#[0-9a-fA-F]{6}", message = "Choose a colour.") @NotNull String brandColor,
            @Size(max = 1000, message = "Use at most 1,000 characters.") String printDetails,
            @Size(max = 1000, message = "Use at most 1,000 characters.") String printFooter,
            @Pattern(regexp = "classic|bold|compact") String printLayout, List<String> modulesOff, Boolean setupDone, int version) {}

    record Me(UUID userId, String name, String email, boolean emailConfirmed, boolean twoStepOn, UUID companyId,
            Companies.Settings company, List<Companies.Company> companies, boolean owner, Map<String, Scope> permissions,
            List<String> modules, List<String> off, Companies.Company trialOf, boolean operator, boolean held, boolean throughCompany) {}

    private final Accounts accounts;
    private final Plans plans;
    private final Sessions sessions;
    private final Companies companies;
    private final RateLimit limit;
    private final List<ModuleManifest> modules;

    private final boolean demo;

    AccountController(Plans plans, Accounts accounts, Sessions sessions, Companies companies, RateLimit limit, List<ModuleManifest> modules, @Value("${modulyard.demo:false}") boolean demo) {
        this.demo = demo;
        this.accounts = accounts;
        this.plans = plans;
        this.sessions = sessions;
        this.companies = companies;
        this.limit = limit;
        this.modules = modules;
    }

    /** The first call from the browser. It also hands out the cross-site protection cookie. */
    @GetMapping("/api/auth/start")
    Map<String, Object> start() {
        return Actor.find().<Map<String, Object>>map(a -> Map.of("signedIn", true, "me", me(), "demo", demo)).orElse(Map.of("signedIn", false, "demo", demo));
    }

    @GetMapping("/api/auth/me")
    Me me() {
        var actor = Actor.current();
        var user = accounts.getUser(actor.userId());
        boolean through = sessions.throughCompany(actor.sessionId());
        return new Me(user.id(), user.name(), user.email(), user.confirmed(), user.twoStepOn(), actor.companyId(),
                actor.companyId() == null ? null : companies.settings(), companies.mine(), actor.everything(),
                new TreeMap<>(actor.permissions()), modules.stream().map(ModuleManifest::key).filter(k -> !actor.modulesOff().contains(k)).toList(), actor.modulesOff().stream().sorted().toList(), actor.companyId() == null ? null : companies.real(), !through && plans.operator(), actor.companyId() != null && companies.held(), through);
    }

    @PostMapping("/api/auth/sign-up")
    void signUp(@Valid @RequestBody SignUp body, HttpServletRequest request, HttpServletResponse response) {
        limit.use("sign-up", request.getRemoteAddr());
        accounts.signUp(body.name(), body.email(), body.password(), body.companyName(), body.countryCode(),
                body.currencyCode(), body.timeZone(), request, response);
    }

    @PostMapping("/api/auth/sign-in")
    Map<String, Boolean> signIn(@Valid @RequestBody SignIn body, HttpServletRequest request, HttpServletResponse response) {
        limit.use("sign-in", request.getRemoteAddr());
        return Map.of("needsTwoStep", accounts.signIn(body.email(), body.password(), request, response));
    }

    @PostMapping("/api/auth/two-step")
    void twoStep(@Valid @RequestBody Code body, HttpServletRequest request, HttpServletResponse response) {
        limit.use("sign-in", request.getRemoteAddr());
        accounts.finishTwoStep(body.code(), request, response);
    }

    @PostMapping("/api/auth/sign-out")
    void signOut(HttpServletRequest request, HttpServletResponse response) {
        sessions.end(request, response);
    }

    @PostMapping("/api/auth/forgot-password")
    void forgot(@Valid @RequestBody EmailOnly body, HttpServletRequest request) {
        limit.use("forgot", request.getRemoteAddr());
        accounts.forgotPassword(body.email());
    }

    @PostMapping("/api/auth/reset-password")
    void reset(@Valid @RequestBody Reset body, HttpServletRequest request) {
        limit.use("token", request.getRemoteAddr());
        accounts.resetPassword(body.token(), body.password());
    }

    @PostMapping("/api/auth/confirm-email")
    void confirm(@Valid @RequestBody Token body, HttpServletRequest request) {
        limit.use("token", request.getRemoteAddr());
        accounts.confirmEmail(body.token());
    }

    @PostMapping("/api/auth/confirm-email/again")
    void confirmAgain(HttpServletRequest request) {
        limit.use("forgot", request.getRemoteAddr());
        accounts.sendConfirmationAgain();
    }

    @PostMapping("/api/auth/invitation")
    Accounts.InvitationView invitation(@Valid @RequestBody Token body, HttpServletRequest request) {
        limit.use("token", request.getRemoteAddr());
        return accounts.viewInvitation(body.token());
    }

    @PostMapping("/api/auth/invitation/accept")
    void accept(@Valid @RequestBody Accept body, HttpServletRequest request, HttpServletResponse response) {
        limit.use("token", request.getRemoteAddr());
        accounts.acceptInvitation(body.token(), body.name(), body.password(), request, response);
    }

    @PostMapping("/api/account/two-step")
    Accounts.TwoStepSetup startTwoStep(@Valid @RequestBody Password body) {
        return accounts.startTwoStep(body.password());
    }

    @PostMapping("/api/account/two-step/confirm")
    Map<String, List<String>> confirmTwoStep(@Valid @RequestBody Code body) {
        return Map.of("recoveryCodes", accounts.confirmTwoStep(body.code()));
    }

    @PostMapping("/api/account/two-step/stop")
    void stopTwoStep(@Valid @RequestBody Password body) {
        accounts.stopTwoStep(body.password());
    }

    @PostMapping("/api/account/password")
    void password(@Valid @RequestBody NewPassword body) {
        accounts.changePassword(body.password(), body.next());
    }

    @GetMapping("/api/account/devices")
    List<Sessions.Device> devices() {
        return sessions.devices(Actor.current().userId(), Actor.current().sessionId());
    }

    @DeleteMapping("/api/account/devices/{id}")
    void endDevice(@PathVariable UUID id) {
        sessions.endDevice(Actor.current().userId(), id);
    }

    @PostMapping("/api/account/devices/end-others")
    void endOthers() {
        sessions.endAll(Actor.current().userId(), Actor.current().sessionId());
    }

    @PostMapping("/api/companies")
    void createCompany(@Valid @RequestBody NewCompany body) {
        var actor = Actor.current();
        if (sessions.throughCompany(actor.sessionId())) throw Problem.notAllowed("You signed in through your company. Sign in with your password for this.");
        var id = accounts.createCompany(actor.userId(), body.companyName(), body.countryCode(), body.currencyCode(), body.timeZone(), false, () -> {});
        sessions.chooseCompany(actor.sessionId(), id);
    }

    @PostMapping("/api/companies/choose")
    void choose(@Valid @RequestBody ChooseCompany body) {
        var wanted = companies.mine().stream().filter(c -> c.id().equals(body.companyId())).findFirst().orElseThrow(Problem::notFound);
        if (wanted.signIn()) throw Problem.notAllowed("This company opens only through its own sign-in.");
        sessions.chooseCompany(Actor.current().sessionId(), body.companyId());
    }

    @PutMapping("/api/company")
    Companies.Settings changeCompany(@Valid @RequestBody CompanySettings b) {
        var now = companies.settings();
        return companies.change(new Companies.Settings(b.name(), b.countryCode(), b.currencyCode(), b.timeZone(),
                b.numberFormat(), b.dateFormat(), b.financialYearMonth(), b.brandColor(), keep(b.printDetails(), now.printDetails()),
                keep(b.printFooter(), now.printFooter()), keep(b.printLayout(), now.printLayout()), keep(b.modulesOff(), now.modulesOff()),
                keep(b.setupDone(), now.setupDone()), now.hasLogo(), b.version()));
    }

    private static <T> T keep(T next, T now) {
        return next == null ? now : next;
    }

    @GetMapping("/api/company/modules")
    List<Companies.Module> modules() {
        return companies.modules();
    }

    @GetMapping("/api/company/logo")
    ResponseEntity<byte[]> logo() {
        var logo = companies.logo();
        if (logo == null) throw Problem.notFound();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(logo.type())).body(logo.content());
    }

    @PostMapping("/api/company/logo")
    void setLogo(@RequestParam MultipartFile file) throws java.io.IOException {
        companies.setLogo(file.getBytes());
    }

    @DeleteMapping("/api/company/logo")
    void removeLogo() {
        companies.setLogo(null);
    }
}
