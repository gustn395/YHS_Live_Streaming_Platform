package com.yhs.livestreaming.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.yhs.livestreaming.architecture.fixture.AllowedMemberConsumer;
import com.yhs.livestreaming.architecture.fixture.AllowedBroadcastConsumer;
import com.yhs.livestreaming.architecture.fixture.AllowedChatConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenBroadcastConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenChatConsumer;
import com.yhs.livestreaming.architecture.fixture.ForbiddenMemberConsumer;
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
import com.yhs.livestreaming.chat.app.api.archfixture.PublicChatContract;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.global.archfixture.ForbiddenGlobalDependency;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import com.yhs.livestreaming.member.app.api.archfixture.LeakyPublicContract;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.streaming.app.StreamStopService;
import com.yhs.livestreaming.streaming.archfixture.CyclicStreamingSide;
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
    void ruleCatchesAReferenceToMemberInternals() { // 규칙이 비어 있지 않고 위반을 실제로 잡는지
        JavaClasses forbidden = new ClassFileImporter().importClasses(ForbiddenMemberConsumer.class, Member.class);
        JavaClasses allowed = new ClassFileImporter()
                .importClasses(AllowedMemberConsumer.class, MemberQueryApi.class, MemberSummary.class);

        assertThatThrownBy(() -> ONLY_MEMBER_PUBLIC_API.check(forbidden)).isInstanceOf(AssertionError.class)
                .hasMessageContaining(ForbiddenMemberConsumer.class.getName());
        assertThatCode(() -> ONLY_MEMBER_PUBLIC_API.check(allowed)).doesNotThrowAnyException();
    }
}
