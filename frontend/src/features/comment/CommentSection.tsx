import { useLayoutEffect, useRef, type ReactNode } from 'react';
import { Link } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import { BROADCAST_TIME_FORMAT } from '../broadcast/broadcastDisplay';
import type { Comment, CommentPage } from './commentApi';
import { CommentForm } from './CommentForm';
import styles from './CommentSection.module.css';
import { COMMENT_TEXT } from './commentText';
import { useCommentList } from './useCommentList';
import { useCommentWrites, type CommentWrites } from './useCommentWrites';

function Time({ value }: { value: string }) {
  return <time dateTime={value}>{BROADCAST_TIME_FORMAT.format(new Date(value))}</time>;
}

/** 본문과 닉네임은 사용자가 쓴 값이다. React 텍스트로만 넣어 HTML로 해석하지 않고, 글 방향 문자가 주변 표시를 바꾸지 않게 격리한다(FE-D179). */
function CommentItem({ comment, children }: { comment: Comment; children: ReactNode }) {
  return (
    <li className={styles.item}>
      <p className={styles.meta}>
        <bdi className={styles.nickname}>{comment.authorNickname}</bdi> <Time value={comment.createdAt} />
        {comment.updatedAt !== comment.createdAt && (
          <>
            {' '}
            ({COMMENT_TEXT.edited} <Time value={comment.updatedAt} />)
          </>
        )}
      </p>
      <p className={styles.content} dir="auto" data-part="content">
        {comment.content}
      </p>
      {children}
    </li>
  );
}

interface ConfirmProps {
  /** 취소 버튼을 찾는 이름. 확인을 새로 열 때와 포커스를 되돌릴 때 쓴다. */
  focusKey: string;
  question: string;
  yes: string;
  no: string;
  blocked: boolean;
  onYes: () => void;
  onNo: () => void;
}

/** 그 자리에서 받는 확인. 포커스는 CommentSection이 옮긴다. 수정창과 함께 자리를 옮기며 다시 마운트될 수 있어 여기서 옮기지 않는다. */
function Confirm({ focusKey, question, yes, no, blocked, onYes, onNo }: ConfirmProps) {
  return (
    <div role="group" aria-label={question} className={styles.confirm}>
      <p>{question}</p>
      <div className={styles.actions}>
        <button type="button" className={styles.danger} aria-disabled={blocked} onClick={() => !blocked && onYes()}>
          {yes}
        </button>
        <button type="button" className={styles.button} data-focus={focusKey} onClick={onNo}>
          {no}
        </button>
      </div>
    </div>
  );
}

/** 내 댓글의 수정·삭제 버튼과 삭제 확인(FE-D185 (1)). */
function CommentActions({ comment, writes }: { comment: Comment; writes: CommentWrites }) {
  const { id } = comment;
  const blocked = writes.pending !== null;
  const deleting = writes.pending?.kind === 'delete' && writes.pending.id === id;
  if (writes.confirming === id) {
    return (
      <Confirm
        focusKey="delete-no"
        question={COMMENT_TEXT.deleteConfirm}
        yes={COMMENT_TEXT.deleteYes}
        no={COMMENT_TEXT.deleteNo}
        blocked={blocked}
        onYes={() => writes.remove(id)}
        onNo={writes.cancelDelete}
      />
    );
  }
  return (
    <div className={styles.actions}>
      <button
        type="button"
        className={styles.button}
        data-focus={`edit-${id}`}
        aria-label={COMMENT_TEXT.editLabel}
        aria-disabled={blocked}
        onClick={() => writes.startEdit(comment)}
      >
        {COMMENT_TEXT.edit}
      </button>
      <button
        type="button"
        className={styles.button}
        data-focus={`delete-${id}`}
        aria-label={deleting ? COMMENT_TEXT.deleting : COMMENT_TEXT.deleteLabel}
        aria-disabled={blocked}
        onClick={() => writes.askDelete(id)}
      >
        {deleting ? COMMENT_TEXT.deleting : COMMENT_TEXT.delete}
      </button>
    </div>
  );
}

/** 수정창. 댓글 자리와 목록 위에서 같은 것을 쓰고, 입력은 useCommentWrites가 갖고 있어 자리를 옮겨도 남는다(FE-D186 (4)). */
function CommentEditor({ edit, writes }: { edit: NonNullable<CommentWrites['edit']>; writes: CommentWrites }) {
  const { pending, discard } = writes;
  const saving = pending?.kind === 'edit';
  return (
    <>
      <CommentForm
        label={COMMENT_TEXT.editInput}
        focusKey="editor"
        submitLabel={COMMENT_TEXT.save}
        action={COMMENT_TEXT.editAction}
        text={edit.text}
        error={edit.error}
        contentRefused={edit.contentRefused}
        sending={saving}
        sendingLabel={COMMENT_TEXT.saving}
        blocked={pending !== null}
        onChange={writes.setEditText}
        onSubmit={writes.save}
      >
        <button type="button" className={styles.button} data-focus="editor-cancel" aria-disabled={saving} onClick={writes.cancelEdit}>
          {COMMENT_TEXT.cancelEdit}
        </button>
      </CommentForm>
      {discard !== null && (
        <Confirm
          focusKey="discard-no"
          question={discard.kind === 'create' ? COMMENT_TEXT.discardOnCreate : COMMENT_TEXT.discardConfirm}
          yes={COMMENT_TEXT.discardYes}
          no={COMMENT_TEXT.discardNo}
          blocked={pending !== null}
          onYes={writes.discardEdit}
          onNo={writes.keepEditing}
        />
      )}
    </>
  );
}

/** 빈 결과 안내 문구. 댓글이 있으면 빈 문자열. page는 0부터다. */
function emptyText({ items, page }: CommentPage): string {
  if (items.length > 0) return '';
  return page > 0 ? COMMENT_TEXT.pageOutOfRange : COMMENT_TEXT.empty;
}

export interface CommentSectionProps {
  client: ApiClient;
  broadcastId: number;
  /** 로그인한 뒤 이 화면으로 돌아오는 로그인 주소. */
  loginHref: string;
  /** 댓글 요청이 방송 없음(404 `BROADCAST_NOT_FOUND`)을 받았다. 방송 삭제 확정과 화면 전환은 상위 화면이 한다(FE-D178, FE-D185). */
  onBroadcastNotFound: () => void;
}

/**
 * 방송 상세의 댓글 영역(조회 FE-D176~FE-D179, 쓰기 FE-D182~FE-D186). 조회 중 표시·페이지 이동·오류·포커스는 방송 목록과 같은 방식이다(FE-D094, FE-D096, FE-D098).
 * 표시는 화면에 보이는 응답 기준, 이동은 요청한 페이지 기준이라 응답 전 연속 이동도 이어진다. 조회는 로그인과 관계없이 한다.
 */
export function CommentSection({ client, broadcastId, loginHref, onBroadcastNotFound }: CommentSectionProps) {
  const { state: auth, reportSessionEnd } = useAuth();
  const memberId = auth.status === 'authenticated' ? principalMemberId(auth.principal) : null;
  const list = useCommentList(client, broadcastId, onBroadcastNotFound);
  const { targetPage, loading, failed, shown } = list;
  const sectionRef = useRef<HTMLElement>(null);
  const loginRef = useRef<HTMLAnchorElement>(null);
  /** 회원 불일치로 작성창이 사라지기 직전에 포커스가 댓글 영역에 있었는지. */
  const focusWasInside = useRef(false);
  const writes = useCommentWrites(client, broadcastId, memberId === null ? null : { epoch: auth.epoch, memberId }, list, {
    onBroadcastNotFound,
    // 인증 상태는 공통 인증이 바꾼다. 여기서는 알리기만 하고 로그아웃·확인·재요청을 하지 않는다(FE-D190 (2))
    onMemberMismatch: (epoch) => {
      focusWasInside.current = sectionRef.current?.contains(document.activeElement) ?? false;
      return reportSessionEnd(epoch, 'reauthRequired');
    },
  });
  const { edit, discard, confirming, pending, pageLocked, memberMismatch } = writes;

  // 포커스를 가진 작성창이 사라졌으면 다음에 할 일인 로그인 링크로 옮긴다(FE-D190 (6))
  useLayoutEffect(() => {
    if (memberMismatch && focusWasInside.current && document.activeElement === document.body) loginRef.current?.focus();
  }, [memberMismatch]);

  const resultsRef = useRef<HTMLDivElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const focusInResults = useRef(false);
  /** 결과 영역에서 마지막으로 포커스를 가진 요소의 data-focus. */
  const lastFocus = useRef<string | undefined>(undefined);
  const opened = useRef<{ edit: number | null; confirming: number | null; discard: object | null }>({ edit: null, confirming: null, discard: null });
  const editId = edit?.comment.id ?? null;

  // 결과 영역 안에서 포커스를 가진 요소가 사라졌으면 그 일을 시작한 버튼이나 입력창, 없으면 다시 시도 또는 결과 영역으로 옮긴다(FE-D098 (1))
  useLayoutEffect(() => {
    const before = opened.current;
    opened.current = { edit: editId, confirming, discard };
    const find = (key: string) => resultsRef.current?.querySelector<HTMLElement>(`[data-focus="${key}"]`) ?? null;
    // 새로 연 확인은 되돌릴 수 있는 쪽(취소)에, 새로 연 수정창은 입력창에 포커스를 둔다
    const openedKey =
      discard !== null && discard !== before.discard
        ? 'discard-no'
        : confirming !== null && confirming !== before.confirming
          ? 'delete-no'
          : editId !== null && editId !== before.edit
            ? 'editor'
            : null;
    if (openedKey !== null) {
      find(openedKey)?.focus();
      return;
    }
    const active = document.activeElement;
    if (!focusInResults.current || (active !== null && active !== document.body)) return;
    const keys = [
      before.confirming !== null && confirming === null && `delete-${before.confirming}`,
      before.edit !== null && editId === null && `edit-${before.edit}`,
      before.discard !== null && discard === null && 'editor',
      lastFocus.current,
    ];
    const target = keys.reduce<HTMLElement | null>((found, key) => found ?? (key ? find(key) : null), null);
    (target ?? retryRef.current ?? resultsRef.current)?.focus();
  }, [loading, shown, editId, confirming, discard]);

  const atFirst = targetPage <= 1 || pageLocked;
  const atLast = (shown !== null && targetPage >= shown.totalPages) || pageLocked;
  const editInList = shown !== null && shown.items.some(({ id }) => id === editId);
  return (
    <section ref={sectionRef} className={styles.section} aria-label={COMMENT_TEXT.title}>
      <div className={styles.header}>
        <h2 className={styles.title}>
          {COMMENT_TEXT.title} {shown !== null && <span className={styles.count}>{shown.totalElements}</span>}
        </h2>
        <button type="button" className={styles.button} onClick={writes.refresh}>
          {COMMENT_TEXT.refresh}
        </button>
      </div>
      {auth.status === 'unauthenticated' && (
        <p className={styles.notice}>
          {memberMismatch ? (
            <span role="alert" className={styles.error}>
              {COMMENT_TEXT.memberMismatch}
            </span>
          ) : (
            <span>{COMMENT_TEXT.loginRequired}</span>
          )}{' '}
          <Link ref={loginRef} to={loginHref}>
            {COMMENT_TEXT.login}
          </Link>
        </p>
      )}
      {auth.status !== 'unauthenticated' && memberId === null && (
        <p className={styles.notice}>{auth.status === 'initializing' && auth.initError === null ? COMMENT_TEXT.checkingLogin : COMMENT_TEXT.readOnly}</p>
      )}
      {memberId !== null && (
        <>
          <CommentForm
            label={COMMENT_TEXT.createInput}
            submitLabel={COMMENT_TEXT.create}
            action={COMMENT_TEXT.createAction}
            text={writes.draft.text}
            error={writes.draft.error}
            contentRefused={writes.draft.contentRefused}
            sending={pending?.kind === 'create'}
            sendingLabel={COMMENT_TEXT.creating}
            blocked={pending !== null}
            onChange={writes.setDraft}
            onSubmit={writes.create}
          />
          <p role="status" className={styles.notice}>
            {writes.notice !== '' && failed ? `${writes.notice} ${COMMENT_TEXT.savedButStale}` : writes.notice}
          </p>
          {writes.error !== '' && (
            <p role="alert" className={styles.error}>
              {writes.error}
            </p>
          )}
        </>
      )}
      {/* live region은 미리 DOM에 두고 문구만 바꾼다 */}
      <p role="status" className={styles.notice}>
        {loading ? COMMENT_TEXT.loading : shown !== null && emptyText(shown)}
      </p>
      <div
        ref={resultsRef}
        tabIndex={-1}
        onFocus={(event) => {
          focusInResults.current = true;
          lastFocus.current = event.target.dataset.focus;
        }}
        onBlur={(event) => {
          const next = event.relatedTarget;
          if (next !== null && !event.currentTarget.contains(next)) focusInResults.current = false;
        }}
      >
        {edit !== null && !editInList && (
          <div className={styles.item}>
            {/* 조회에 실패해 목록이 없을 때는 이 페이지에 없다고 말할 수 없다 */}
            {shown !== null && <p className={styles.meta}>{COMMENT_TEXT.editElsewhere}</p>}
            <CommentEditor edit={edit} writes={writes} />
          </div>
        )}
        {failed && (
          <div role="alert">
            <p>{COMMENT_TEXT.loadError}</p>
            <button ref={retryRef} type="button" className={styles.button} onClick={list.reload}>
              {COMMENT_TEXT.retry}
            </button>
          </div>
        )}
        {shown !== null && shown.items.length > 0 && (
          <>
            <ul className={styles.list} aria-busy={loading || undefined}>
              {shown.items.map((comment) => (
                <CommentItem key={comment.id} comment={comment}>
                  {edit !== null && comment.id === editId ? (
                    <CommentEditor edit={edit} writes={writes} />
                  ) : (
                    memberId !== null && comment.authorId === memberId && <CommentActions comment={comment} writes={writes} />
                  )}
                </CommentItem>
              ))}
            </ul>
            <nav className={styles.pagination} aria-label={COMMENT_TEXT.pagination}>
              <button type="button" className={styles.button} aria-disabled={atFirst} onClick={() => !atFirst && writes.goTo(targetPage - 1)}>
                {COMMENT_TEXT.prev}
              </button>
              {/* 전체 수가 잠시 목록보다 적을 수 있다(CM-D014 (4)). 전체 페이지를 현재 페이지보다 작게 보이지 않는다 */}
              <span>{COMMENT_TEXT.pageStatus(shown.page + 1, Math.max(shown.totalPages, shown.page + 1))}</span>
              <button type="button" className={styles.button} aria-disabled={atLast} onClick={() => !atLast && writes.goTo(targetPage + 1)}>
                {COMMENT_TEXT.next}
              </button>
            </nav>
          </>
        )}
        {shown !== null && shown.items.length === 0 && shown.page > 0 && (
          <button type="button" className={styles.button} aria-disabled={pageLocked} onClick={() => writes.goTo(1)}>
            {COMMENT_TEXT.firstPage}
          </button>
        )}
      </div>
    </section>
  );
}
