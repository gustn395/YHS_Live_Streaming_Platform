package com.yhs.livestreaming.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.yhs.livestreaming.architecture.fixture.AllowedMemberConsumer;
import com.yhs.livestreaming.architecture.fixture.AllowedBroadcastConsumer;
import com.yhs.livestreaming.architecture.fixture.AllowedChatConsumer;
import com.yhs.livestreaming.architecture.fixture.AllowedDonationConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenBroadcastConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenChatConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenCommentConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenDonationConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenMemberConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenStreamingConsumer;
import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.archfixture.LeakyBroadcastContract;
import com.yhs.livestreaming.broadcast.archfixture.CyclicBroadcastSide;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.in.archfixture.ReadingEntry;
import com.yhs.livestreaming.broadcast.in.archfixture.RepositoryAccessingEntry;
import com.yhs.livestreaming.broadcast.in.archfixture.StateChangingEntry;
import com.yhs.livestreaming.broadcast.out.BroadcastRepositoryAdapter;
import com.yhs.livestreaming.chat.app.ChatDonationService;
import com.yhs.livestreaming.chat.app.api.archfixture.PublicChatContract;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.comment.app.CommentDetail;
import com.yhs.livestreaming.comment.app.archfixture.InAccessingService;
import com.yhs.livestreaming.comment.app.archfixture.OutAccessingService;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.archfixture.AppAccessingDomain;
import com.yhs.livestreaming.comment.in.archfixture.CommentEditingEntry;
import com.yhs.livestreaming.comment.in.archfixture.CommentReadingEntry;
import com.yhs.livestreaming.comment.in.archfixture.OutAccessingEntry;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.comment.out.CommentRepositoryAdapter;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.archfixture.LeakyDonationContract;
import com.yhs.livestreaming.donation.app.archfixture.ChatReferencingDonation;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.member.app.limit.RequestRateLimiter;
import com.yhs.livestreaming.member.app.profile.MemberStatusLockStore;
import com.yhs.livestreaming.member.in.archfixture.RateLimiterUsingEntry;
import com.yhs.livestreaming.member.in.archfixture.StatusLockAccessingEntry;
import com.yhs.livestreaming.member.out.MemberStatusLockStoreAdapter;
import com.yhs.livestreaming.member.out.redis.RedisRequestRateLimiter;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.global.archfixture.ForbiddenGlobalDependency;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import com.yhs.livestreaming.member.app.api.archfixture.LeakyPublicContract;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.streaming.app.StreamStopService;
import com.yhs.livestreaming.streaming.archfixture.CyclicStreamingSide;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * GL-T019: 모듈 경계(G-D015). 운영 코드 전체(테스트 제외)를 읽어 규칙을 검사하고, 규칙이 실제 위반을 잡는지 테스트 전용
 * 대상(fixture)으로 따로 확인한다. app 모듈 테스트 클래스패스에 모든 도메인 모듈이 있다.
 */
class ModuleBoundaryTest {

    private static final String BASE = "com.yhs.livestreaming";
    private static final String[] DOMAIN_MODULES = {
        BASE + ".member..", BASE + ".broadcast..", BASE + ".streaming..", BASE + ".chat..",
        BASE + ".comment..", BASE + ".donation..", BASE + ".recording.."
    };

    /** member 밖의 코드는 member 중 공개 패키지(`member.app.api`)만 참조한다(MB-D029). */
    static final ArchRule ONLY_MEMBER_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".member..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".member..")
                    .and(not(resideInAPackage(BASE + ".member.app.api.."))))
            .as("member 밖의 코드는 member.app.api 패키지만 참조한다(G-D015)");

    /** 방송 삭제 이벤트 공개 패키지 도입 시 같은 경계 규칙을 적용한다(G-D015). */
    static final ArchRule ONLY_BROADCAST_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".broadcast..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".broadcast..")
                    .and(not(resideInAPackage(BASE + ".broadcast.app.api.."))))
            .as("broadcast 밖의 코드는 broadcast.app.api 패키지만 참조한다(G-D015)");

    /** chat 밖의 코드는 chat 중 공개 패키지만 참조한다(G-D015, CH-T037). 지금은 chat 공개 계약이 없어 허용되는 참조도 없다. */
    static final ArchRule ONLY_CHAT_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".chat..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".chat..")
                    .and(not(resideInAPackage(BASE + ".chat.app.api.."))))
            .as("chat 밖의 코드는 chat.app.api 패키지만 참조한다(G-D015)");

    static final ArchRule BROADCAST_PUBLIC_API_IS_SELF_CONTAINED = noClasses()
            .that().resideInAPackage(BASE + ".broadcast.app.api..")
            .should().dependOnClassesThat(resideInAPackage(BASE + "..")
                    .and(not(resideInAPackage(BASE + ".broadcast.app.api.."))))
            .as("broadcast.app.api는 broadcast 내부·다른 모듈 타입을 드러내지 않는다(G-D015)");

    /**
     * Broadcast Entity의 상태를 바꾸는 메서드(생성 포함). getter·순수 판정(isDeletableStatus 등)은 넣지 않는다.
     * Broadcast에 상태 변경 메서드를 더하면 이 집합도 함께 고친다(이름으로 고정한 목록이라 저절로 늘지 않는다).
     */
    private static final Set<String> BROADCAST_STATE_CHANGING_METHODS =
            Set.of("create", "updateDetails", "softDelete", "start", "interrupt", "resume", "end");

    private static final DescribedPredicate<JavaMethodCall> CHANGES_BROADCAST_STATE = DescribedPredicate.describe(
            "Broadcast 상태 변경 메서드 " + BROADCAST_STATE_CHANGING_METHODS,
            call -> call.getTargetOwner().isAssignableTo(Broadcast.class)
                    && BROADCAST_STATE_CHANGING_METHODS.contains(call.getName()));

    /**
     * BC-D072 (5)·원문 완료 기준 4: JSP·REST 진입 계층(`broadcast.in`)은 같은 app 계층으로 처리한다. 저장소에 직접 접근하거나
     * Entity 상태를 직접 바꾸지 않는다. 요청·응답 DTO, Enum, Entity getter·순수 판정 참조는 막지 않는다.
     */
    static final ArchRule BROADCAST_ENTRY_USES_APP_LAYER = noClasses()
            .that().resideInAPackage(BASE + ".broadcast.in..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".broadcast.out..")
                    .or(assignableTo(BroadcastRepository.class)))
            .orShould().callMethodWhere(CHANGES_BROADCAST_STATE)
            .as("broadcast.in은 저장소에 직접 접근하거나 Broadcast 상태를 직접 바꾸지 않는다(BC-D072)");

    /** comment·streaming 밖의 코드는 각 모듈의 공개 패키지만 참조한다(G-D015, RF-02). 지금은 두 모듈 모두 공개 계약이 없다. */
    static final ArchRule ONLY_STREAMING_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".streaming..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".streaming..")
                    .and(not(resideInAPackage(BASE + ".streaming.app.api.."))))
            .as("streaming 밖의 코드는 streaming.app.api 패키지만 참조한다(G-D015)");

    static final ArchRule ONLY_COMMENT_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".comment..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".comment..")
                    .and(not(resideInAPackage(BASE + ".comment.app.api.."))))
            .as("comment 밖의 코드는 comment.app.api 패키지만 참조한다(G-D015)");

    /** donation 밖의 코드는 공개 패키지만 참조한다(G-D015, DN-W03). 소비 포트는 Chat이 구현한다(CH-W13). */
    static final ArchRule ONLY_DONATION_PUBLIC_API = noClasses()
            .that().resideOutsideOfPackage(BASE + ".donation..")
            .should().dependOnClassesThat(resideInAPackage(BASE + ".donation..")
                    .and(not(resideInAPackage(BASE + ".donation.app.api.."))))
            .as("donation 밖의 코드는 donation.app.api 패키지만 참조한다(G-D015)");

    static final ArchRule DONATION_PUBLIC_API_IS_SELF_CONTAINED = noClasses()
            .that().resideInAPackage(BASE + ".donation.app.api..")
            .should().dependOnClassesThat(resideInAPackage(BASE + "..")
                    .and(not(resideInAPackage(BASE + ".donation.app.api.."))))
            .as("donation.app.api는 donation 내부·다른 모듈 타입을 드러내지 않는다(G-D015, DN-D013)");

    /** 알림 방향은 Chat이 donation의 소비 포트를 구현하는 쪽뿐이다. chat의 공개 계약도 참조하지 않는다. */
    static final ArchRule DONATION_DOES_NOT_USE_CHAT = noClasses()
            .that().resideInAPackage(BASE + ".donation..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".chat..")
            .as("donation은 chat을 참조하지 않는다(DN-D013)");

    /** G-D025 (1): 계층 의존 방향. 다른 모듈 참조는 공개 API 규칙이 따로 막는다. */
    static final ArchRule IN_DOES_NOT_USE_OUT = noClasses()
            .that().resideInAPackage(BASE + ".*.in..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".*.out..")
            .as("in은 out을 참조하지 않는다(G-D025)");

    static final ArchRule APP_DOES_NOT_USE_IN_OR_OUT = noClasses()
            .that().resideInAPackage(BASE + ".*.app..")
            .should().dependOnClassesThat().resideInAnyPackage(BASE + ".*.in..", BASE + ".*.out..")
            .as("app은 in·out을 참조하지 않는다(G-D025)");

    static final ArchRule DOMAIN_IS_INNERMOST = noClasses()
            .that().resideInAPackage(BASE + ".*.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(BASE + ".*.app..", BASE + ".*.in..", BASE + ".*.out..")
            .as("domain은 app·in·out을 참조하지 않는다(G-D025)");

    /**
     * 영속 저장소 Port(RF-02 ④): app 패키지의 인터페이스 가운데 out 구현체가 DB에 접근하는 것. 이름이 아니라 구현체의 책임으로
     * 판정한다(이름에 Repository가 없는 MemberStatusLockStore도 포함). Redis·SMTP·STOMP 등 DB가 아닌 Port는 대상이 아니다.
     */
    static final DescribedPredicate<JavaClass> PERSISTENCE_PORT = DescribedPredicate.describe(
            "영속 저장소 Port(out 구현체가 DB에 접근하는 app 인터페이스)",
            type -> type.isInterface() && resideInAPackage(BASE + ".*.app..").test(type)
                    && type.getAllSubclasses().stream().anyMatch(ModuleBoundaryTest::isDatabaseAdapter));

    /** DB 접근 타입: Spring Data Repository(모든 *JpaRepository), JPA EntityManager, JDBC. */
    private static final List<String> DATABASE_ACCESS_TYPES = List.of(
            "org.springframework.data.repository.Repository", "jakarta.persistence.EntityManager",
            "org.springframework.jdbc.core.JdbcOperations", "org.springframework.jdbc.core.simple.JdbcClient");

    private static boolean isDatabaseAdapter(JavaClass type) {
        return resideInAPackage(BASE + ".*.out..").test(type) && type.getDirectDependenciesFromSelf().stream()
                .map(Dependency::getTargetClass)
                .anyMatch(target -> DATABASE_ACCESS_TYPES.stream().anyMatch(target::isAssignableTo));
    }

    /** G-D025 (2)·BC-D072 (5) 형식: 진입 계층은 영속 저장소 Port를 직접 쓰지 않고 같은 모듈 app 서비스를 거친다. */
    static final ArchRule ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS = noClasses()
            .that().resideInAPackage(BASE + ".*.in..")
            .should().dependOnClassesThat(PERSISTENCE_PORT)
            .as("in은 영속 저장소 Port에 직접 접근하지 않는다(G-D025, BC-D072)");

    /** Comment Entity의 상태를 바꾸는 메서드(생성 포함). Comment에 상태 변경 메서드를 더하면 이 집합도 함께 고친다. */
    private static final Set<String> COMMENT_STATE_CHANGING_METHODS = Set.of("create", "edit", "softDelete");

    private static final DescribedPredicate<JavaMethodCall> CHANGES_COMMENT_STATE = DescribedPredicate.describe(
            "Comment 상태 변경 메서드 " + COMMENT_STATE_CHANGING_METHODS,
            call -> call.getTargetOwner().isAssignableTo(Comment.class)
                    && COMMENT_STATE_CHANGING_METHODS.contains(call.getName()));

    /** G-D025 (2): comment.in은 Comment를 읽기만 하고 상태를 직접 바꾸지 않는다(BC-D072 (5)와 같은 형식, RF-02 ④ Q1=c). */
    static final ArchRule COMMENT_ENTRY_DOES_NOT_CHANGE_STATE = noClasses()
            .that().resideInAPackage(BASE + ".comment.in..")
            .should().callMethodWhere(CHANGES_COMMENT_STATE)
            .as("comment.in은 Comment 상태를 직접 바꾸지 않는다(G-D025, BC-D072)");

    /** global은 도메인 모듈을 참조하지 않는다(G-D001). */
    static final ArchRule GLOBAL_DOES_NOT_DEPEND_ON_DOMAINS = noClasses()
            .that().resideInAPackage(BASE + ".global..")
            .should().dependOnClassesThat().resideInAnyPackage(DOMAIN_MODULES)
            .as("global은 도메인 모듈을 참조하지 않는다(G-D015, G-D001)");

    /** 공개 패키지는 member 내부 타입(도메인 enum·엔티티 등)을 드러내지 않는다: 프로젝트 안에서는 자기 패키지만 참조한다. */
    static final ArchRule PUBLIC_API_IS_SELF_CONTAINED = noClasses()
            .that().resideInAPackage(BASE + ".member.app.api..")
            .should().dependOnClassesThat(resideInAPackage(BASE + "..")
                    .and(not(resideInAPackage(BASE + ".member.app.api.."))))
            .as("member.app.api는 member 내부·다른 모듈 타입을 드러내지 않는다(G-D015, MB-D029)");

    /**
     * ST-T029: 모듈 사이 순환 의존이 없다. 조각은 G-D015의 실제 모듈 단위(`com.yhs.livestreaming.<모듈>`, global 포함)이고
     * 모듈 안 패키지 사이의 순환은 보지 않는다. 기본 패키지의 기동 클래스는 어느 모듈에도 속하지 않아 제외된다.
     */
    static final ArchRule MODULES_ARE_FREE_OF_CYCLES = slices()
            .matching(BASE + ".(*)..")
            .namingSlices("$1 모듈")
            .should().beFreeOfCycles()
            .as("모듈(global·member·broadcast·streaming 등) 사이에 순환 의존이 없다(G-D015, ST-T029)");

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    @Test
    void productionClassesOfEveryModuleAreImported() { // 클래스를 못 읽어 규칙이 빈 집합에 통과하는 일을 막는다
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(Member.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(MemberQueryApi.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(Broadcast.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(BroadcastDeletedEvent.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(
                com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi.class)).isTrue(); // BC-W08 공개 계약도 규칙 대상
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(
                com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(
                PRODUCTION.contain(com.yhs.livestreaming.global.auth.AuthenticatedMember.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ForbiddenMemberConsumer.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ForbiddenGlobalDependency.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(LeakyPublicContract.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ForbiddenBroadcastConsumer.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(LeakyBroadcastContract.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(StateChangingEntry.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(RepositoryAccessingEntry.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ReadingEntry.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(CyclicStreamingSide.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(CyclicBroadcastSide.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain( // ST-T029 순환 규칙 대상(streaming 운영 코드)
                StreamStopService.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain( // BC-D072 규칙 대상(패키지 전용 클래스라 이름으로 확인)
                BASE + ".broadcast.in.ManageBroadcastViewController")).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(BASE + ".broadcast.in.ApiV1BroadcastController")).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ChatMessage.class)).isTrue(); // CH-T037 chat 운영 코드
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ForbiddenChatConsumer.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(Comment.class)).isTrue(); // CM-T030 comment 운영 코드
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(StreamSession.class)).isTrue(); // RF-02 streaming 규칙 대상
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(CommentRepositoryAdapter.class)).isTrue(); // 계층 규칙 대상
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(ForbiddenStreamingConsumer.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(CommentEditingEntry.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(OutAccessingEntry.class)).isFalse();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(StatusLockAccessingEntry.class)).isFalse();
    }

    @Test
    void broadcastEntryUsesTheAppLayer() { // BC-T033(BC-W11)
        BROADCAST_ENTRY_USES_APP_LAYER.check(PRODUCTION);
    }

    @Test
    void ruleCatchesBroadcastEntryChangingStateOrUsingTheRepository() {
        JavaClasses stateChanging = new ClassFileImporter().importClasses(StateChangingEntry.class, Broadcast.class);
        JavaClasses repositoryAccessing = new ClassFileImporter()
                .importClasses(RepositoryAccessingEntry.class, BroadcastRepository.class);
        JavaClasses reading = new ClassFileImporter().importClasses(ReadingEntry.class, BroadcastService.class,
                Broadcast.class, BroadcastStatus.class);

        assertThatThrownBy(() -> BROADCAST_ENTRY_USES_APP_LAYER.check(stateChanging)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(StateChangingEntry.class.getName()).hasMessageContaining("end(");
        assertThatThrownBy(() -> BROADCAST_ENTRY_USES_APP_LAYER.check(repositoryAccessing))
                .isInstanceOf(AssertionError.class).hasMessageContaining(RepositoryAccessingEntry.class.getName());
        assertThatCode(() -> BROADCAST_ENTRY_USES_APP_LAYER.check(reading)).doesNotThrowAnyException();
    }

    @Test
    void otherModulesUseOnlyTheBroadcastPublicApi() {
        ONLY_BROADCAST_PUBLIC_API.check(PRODUCTION);
    }

    @Test
    void broadcastPublicApiExposesNoInternalTypes() {
        BROADCAST_PUBLIC_API_IS_SELF_CONTAINED.check(PRODUCTION);
    }

    @Test
    void ruleCatchesAReferenceToBroadcastInternals() {
        JavaClasses forbidden = new ClassFileImporter().importClasses(ForbiddenBroadcastConsumer.class, Broadcast.class);
        JavaClasses allowed = new ClassFileImporter().importClasses(AllowedBroadcastConsumer.class, BroadcastDeletedEvent.class);

        assertThatThrownBy(() -> ONLY_BROADCAST_PUBLIC_API.check(forbidden)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenBroadcastConsumer.class.getName());
        assertThatCode(() -> ONLY_BROADCAST_PUBLIC_API.check(allowed)).doesNotThrowAnyException();
    }

    @Test
    void ruleCatchesBroadcastContractLeakingInternalTypes() {
        JavaClasses leaky = new ClassFileImporter().importClasses(LeakyBroadcastContract.class, BroadcastStatus.class);
        JavaClasses clean = new ClassFileImporter().importClasses(BroadcastDeletedEvent.class);

        assertThatThrownBy(() -> BROADCAST_PUBLIC_API_IS_SELF_CONTAINED.check(leaky)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(LeakyBroadcastContract.class.getName());
        assertThatCode(() -> BROADCAST_PUBLIC_API_IS_SELF_CONTAINED.check(clean)).doesNotThrowAnyException();
    }

    @Test
    void otherModulesUseOnlyTheChatPublicApi() { // CH-T037(CH-W12)
        ONLY_CHAT_PUBLIC_API.check(PRODUCTION);
    }

    @Test
    void ruleCatchesAReferenceToChatInternals() {
        JavaClasses forbidden = new ClassFileImporter().importClasses(ForbiddenChatConsumer.class, ChatMessage.class);
        JavaClasses allowed = new ClassFileImporter().importClasses(AllowedChatConsumer.class, PublicChatContract.class);

        assertThatThrownBy(() -> ONLY_CHAT_PUBLIC_API.check(forbidden)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenChatConsumer.class.getName());
        assertThatCode(() -> ONLY_CHAT_PUBLIC_API.check(allowed)).doesNotThrowAnyException();
    }

    @Test
    void otherModulesUseOnlyTheMemberPublicApi() {
        ONLY_MEMBER_PUBLIC_API.check(PRODUCTION);
    }

    @Test
    void globalDoesNotDependOnDomainModules() {
        GLOBAL_DOES_NOT_DEPEND_ON_DOMAINS.check(PRODUCTION);
    }

    @Test
    void publicApiExposesNoInternalTypes() {
        PUBLIC_API_IS_SELF_CONTAINED.check(PRODUCTION);
    }

    @Test
    void ruleCatchesGlobalDependingOnADomainModule() { // 공개 인터페이스라도 global에서는 참조할 수 없다
        JavaClasses violating = new ClassFileImporter()
                .importClasses(ForbiddenGlobalDependency.class, MemberQueryApi.class);

        assertThatThrownBy(() -> GLOBAL_DOES_NOT_DEPEND_ON_DOMAINS.check(violating)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenGlobalDependency.class.getName());
    }

    @Test
    void ruleCatchesAPublicContractLeakingInternalTypes() {
        JavaClasses leaky = new ClassFileImporter().importClasses(LeakyPublicContract.class, AccountStatus.class);
        JavaClasses clean = new ClassFileImporter().importClasses(MemberQueryApi.class, MemberSummary.class,
                MemberAccountStatus.class);

        assertThatThrownBy(() -> PUBLIC_API_IS_SELF_CONTAINED.check(leaky)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(LeakyPublicContract.class.getName());
        assertThatCode(() -> PUBLIC_API_IS_SELF_CONTAINED.check(clean)).doesNotThrowAnyException();
    }

    @Test
    void modulesHaveNoCyclicDependencies() { // ST-T029
        MODULES_ARE_FREE_OF_CYCLES.check(PRODUCTION);
    }

    @Test
    void ruleCatchesACycleBetweenModules() { // 규칙이 비어 있지 않고 모듈 사이 순환을 실제로 잡는지
        JavaClasses cyclic = new ClassFileImporter().importClasses(CyclicStreamingSide.class, CyclicBroadcastSide.class);
        JavaClasses oneWay = new ClassFileImporter().importClasses(AllowedBroadcastConsumer.class, BroadcastDeletedEvent.class);

        assertThatThrownBy(() -> MODULES_ARE_FREE_OF_CYCLES.check(cyclic)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(CyclicStreamingSide.class.getName())
                .hasMessageContaining(CyclicBroadcastSide.class.getName());
        assertThatCode(() -> MODULES_ARE_FREE_OF_CYCLES.check(oneWay)).doesNotThrowAnyException();
    }

    @Test
    void otherModulesUseOnlyTheStreamingAndCommentPublicApi() { // RF-02(G-D015)
        ONLY_STREAMING_PUBLIC_API.check(PRODUCTION);
        ONLY_COMMENT_PUBLIC_API.check(PRODUCTION);
    }

    @Test
    void ruleCatchesAReferenceToStreamingOrCommentInternals() {
        JavaClasses streaming = new ClassFileImporter()
                .importClasses(ForbiddenStreamingConsumer.class, StreamSession.class);
        JavaClasses comment = new ClassFileImporter().importClasses(ForbiddenCommentConsumer.class, Comment.class);
        JavaClasses outside = new ClassFileImporter()
                .importClasses(AllowedBroadcastConsumer.class, BroadcastDeletedEvent.class);

        assertThatThrownBy(() -> ONLY_STREAMING_PUBLIC_API.check(streaming)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenStreamingConsumer.class.getName());
        assertThatThrownBy(() -> ONLY_COMMENT_PUBLIC_API.check(comment)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenCommentConsumer.class.getName());
        assertThatCode(() -> ONLY_STREAMING_PUBLIC_API.check(outside)).doesNotThrowAnyException();
        assertThatCode(() -> ONLY_COMMENT_PUBLIC_API.check(outside)).doesNotThrowAnyException();
    }

    @Test
    void otherModulesUseOnlyTheDonationPublicApi() { // DN-W03(G-D015)
        // chat이 donation을 실제로 쓰므로 이 규칙과 순환 검사가 빈 대상으로 통과하지 않는다(CH-W13)
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.get(ChatDonationService.class)
                .isAssignableTo(DonationCompletedConsumer.class)).isTrue();
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(DonationOrder.class)).isTrue();
        ONLY_DONATION_PUBLIC_API.check(PRODUCTION);
    }

    @Test
    void ruleCatchesAReferenceToDonationInternals() {
        JavaClasses donation = new ClassFileImporter()
                .importClasses(ForbiddenDonationConsumer.class, DonationOrder.class);

        assertThatThrownBy(() -> ONLY_DONATION_PUBLIC_API.check(donation)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenDonationConsumer.class.getName());
        JavaClasses allowed = new ClassFileImporter()
                .importClasses(AllowedDonationConsumer.class, DonationCompletedConsumer.class);
        assertThatCode(() -> ONLY_DONATION_PUBLIC_API.check(allowed)).doesNotThrowAnyException();
    }

    @Test
    void donationPublicApiExposesNoInternalTypesAndDonationDoesNotUseChat() { // DN-T029(DN-W06)
        org.assertj.core.api.Assertions.assertThat(PRODUCTION.contain(DonationCompletedConsumer.class)).isTrue();
        DONATION_PUBLIC_API_IS_SELF_CONTAINED.check(PRODUCTION);
        DONATION_DOES_NOT_USE_CHAT.check(PRODUCTION);
    }

    @Test
    void rulesCatchALeakyDonationContractAndAReferenceToChat() {
        JavaClasses leaky = new ClassFileImporter()
                .importClasses(LeakyDonationContract.class, DonationOrderStatus.class);
        JavaClasses chat = new ClassFileImporter()
                .importClasses(ChatReferencingDonation.class, PublicChatContract.class);

        assertThatThrownBy(() -> DONATION_PUBLIC_API_IS_SELF_CONTAINED.check(leaky)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(LeakyDonationContract.class.getName());
        assertThatThrownBy(() -> DONATION_DOES_NOT_USE_CHAT.check(chat)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ChatReferencingDonation.class.getName());
    }

    @Test
    void layersDependInwardOnly() { // G-D025 (1)
        IN_DOES_NOT_USE_OUT.check(PRODUCTION);
        APP_DOES_NOT_USE_IN_OR_OUT.check(PRODUCTION);
        DOMAIN_IS_INNERMOST.check(PRODUCTION);
    }

    @Test
    void layerRulesCatchOutwardDependencies() {
        JavaClasses inToOut = new ClassFileImporter()
                .importClasses(OutAccessingEntry.class, CommentRepositoryAdapter.class);
        JavaClasses appToOut = new ClassFileImporter()
                .importClasses(OutAccessingService.class, CommentRepositoryAdapter.class);
        JavaClasses appToIn = new ClassFileImporter().importClasses(InAccessingService.class, CommentResponse.class);
        JavaClasses domainToApp = new ClassFileImporter().importClasses(AppAccessingDomain.class, CommentDetail.class);
        JavaClasses inReadsSameModuleDomain = new ClassFileImporter() // G-D025 (2): 같은 모듈 in → domain 읽기는 허용
                .importClasses(CommentReadingEntry.class, Comment.class, ReadingEntry.class, Broadcast.class,
                        BroadcastStatus.class, BroadcastService.class);

        assertThatThrownBy(() -> IN_DOES_NOT_USE_OUT.check(inToOut)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(OutAccessingEntry.class.getName());
        assertThatThrownBy(() -> APP_DOES_NOT_USE_IN_OR_OUT.check(appToOut)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(OutAccessingService.class.getName());
        assertThatThrownBy(() -> APP_DOES_NOT_USE_IN_OR_OUT.check(appToIn)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(InAccessingService.class.getName());
        assertThatThrownBy(() -> DOMAIN_IS_INNERMOST.check(domainToApp)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(AppAccessingDomain.class.getName());
        assertThatCode(() -> IN_DOES_NOT_USE_OUT.check(inReadsSameModuleDomain)).doesNotThrowAnyException();
        assertThatCode(() -> DOMAIN_IS_INNERMOST.check(inReadsSameModuleDomain)).doesNotThrowAnyException();
        assertThatCode(() -> ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS.check(inReadsSameModuleDomain))
                .doesNotThrowAnyException();
        assertThatCode(() -> COMMENT_ENTRY_DOES_NOT_CHANGE_STATE.check(inReadsSameModuleDomain))
                .doesNotThrowAnyException();
    }

    /** RF-02 ④ 조건: 영속 저장소 Port 판정은 아래 목록을 빠짐없이 찾고, DB가 아닌 Port는 넣지 않는다. */
    @Test
    void persistencePortPredicateFindsExactlyTheDatabasePorts() {
        Set<String> found = PRODUCTION.stream().filter(PERSISTENCE_PORT).map(JavaClass::getSimpleName)
                .collect(java.util.stream.Collectors.toSet());

        org.assertj.core.api.Assertions.assertThat(found).containsExactlyInAnyOrder(
                "MemberRepository", "GoogleAccountRepository", "WithdrawalRepository", "AdminMemberChangeRepository",
                "AdminMemberQueryRepository", "MemberStatusLockStore", "ExpiredPendingMemberStore",
                "BroadcastRepository", "BroadcastInfoRepository", "StreamSessionRepository", "ChatMessageRepository",
                "CommentRepository", "DonationOrderRepository", "DonationRepository", "DonationOutboxRepository",
                "PublicDonationRepository", "RecordingRepository", "PostprocessRepository",
                "PublishObservationRepository", "UploadRepository", "ReconcileRepository", "ReplayRepository",
                "PurgeRepository");
        org.assertj.core.api.Assertions.assertThat(found).doesNotContain( // in이 정상적으로 쓰는 DB 밖 Port 포함
                "RequestRateLimiter", "OAuthStateStore", "ChatBroadcastNoticePublisher", "LoginSessionStore",
                "OtpChallengeStore", "ChatPresenceStore", "MediaSessionReader", "OtpMailSender");
    }

    @Test
    void entryDoesNotUsePersistencePorts() { // G-D025 (2), BC-D072 (5)
        ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS.check(PRODUCTION);
        COMMENT_ENTRY_DOES_NOT_CHANGE_STATE.check(PRODUCTION);
    }

    @Test
    void ruleCatchesEntryUsingPersistencePortsOrChangingComment() {
        JavaClasses broadcastPort = new ClassFileImporter().importClasses(RepositoryAccessingEntry.class,
                BroadcastRepository.class, BroadcastRepositoryAdapter.class);
        JavaClasses statusLockPort = new ClassFileImporter().importClasses(StatusLockAccessingEntry.class,
                MemberStatusLockStore.class, MemberStatusLockStoreAdapter.class);
        JavaClasses redisPort = new ClassFileImporter().importClasses(RateLimiterUsingEntry.class,
                RequestRateLimiter.class, RedisRequestRateLimiter.class);
        JavaClasses commentEditing = new ClassFileImporter().importClasses(CommentEditingEntry.class, Comment.class);

        assertThatThrownBy(() -> ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS.check(broadcastPort))
                .isInstanceOf(AssertionError.class).hasMessageContaining(RepositoryAccessingEntry.class.getName());
        assertThatThrownBy(() -> ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS.check(statusLockPort))
                .isInstanceOf(AssertionError.class).hasMessageContaining(StatusLockAccessingEntry.class.getName());
        assertThatCode(() -> ENTRY_DOES_NOT_USE_PERSISTENCE_PORTS.check(redisPort)).doesNotThrowAnyException();
        assertThatThrownBy(() -> COMMENT_ENTRY_DOES_NOT_CHANGE_STATE.check(commentEditing))
                .isInstanceOf(AssertionError.class).hasMessageContaining(CommentEditingEntry.class.getName())
                .hasMessageContaining("edit(");
    }

    @Test
    void ruleCatchesAReferenceToMemberInternals() { // 규칙이 비어 있지 않고 위반을 실제로 잡는지
        JavaClasses forbidden = new ClassFileImporter().importClasses(ForbiddenMemberConsumer.class, Member.class);
        JavaClasses allowed = new ClassFileImporter()
                .importClasses(AllowedMemberConsumer.class, MemberQueryApi.class, MemberSummary.class);

        assertThatThrownBy(() -> ONLY_MEMBER_PUBLIC_API.check(forbidden)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenMemberConsumer.class.getName());
        assertThatCode(() -> ONLY_MEMBER_PUBLIC_API.check(allowed)).doesNotThrowAnyException();
    }
}
