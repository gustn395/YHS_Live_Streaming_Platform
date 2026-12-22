import { useQueryClient } from '@tanstack/react-query';
import { useLayoutEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { createComment, deleteComment, updateComment, type Comment } from './commentApi';
import { checkCommentContent } from './commentContent';
import { COMMENT_TEXT } from './commentText';
import { dropInactivePages, readWriteMark, settleAwayWrite } from './commentQueries';
import { classifyWriteFailure, type WriteFailure } from './commentWriteOutcome';
import type { CommentListView } from './useCommentList';

/** 버릴지 확인한 뒤에 할 일(FE-D186 (2)·(3)·(5)). 확인받는 동안 바뀔 수 있는 값은 담지 않고 실행할 때 다시 읽는다. */
type DiscardAction = { kind: 'page'; page: number } | { kind: 'edit'; id: number } | { kind: 'close' } | { kind: 'create' };

/** 입력창의 글과 실패 안내. contentRefused는 서버가 본문을 거부했다는 뜻이고, 글을 고치면 안내와 함께 지운다. */
interface Input {
  text: string;
  error: string;
  contentRefused: boolean;
}
const freshInput = (text: string): Input => ({ text, error: '', contentRefused: false });
const withText = (current: Input, text: string): Input => (current.contentRefused ? freshInput(text) : { ...current, text });
const refusedWith = (failure: WriteFailure, error: string) => ({ error, contentRefused: failure === 'invalid' });

interface WriteState {
  /** 이 상태의 주인(인증 세대와 회원). 바뀌면 쓰던 내용과 안내를 모두 버린다. */
  subject: string | null;
  draft: Input;
  /** 수정 중인 댓글. 목록 항목과 생명주기를 나눠, 목록에서 사라져도 남는다(FE-D186 (4)). */
  edit: (Input & { comment: Comment }) | null;
  discard: DiscardAction | null;
  /** 삭제 확인을 받는 중인 댓글. */
  confirming: number | null;
  /** 끝나지 않은 쓰기. id는 수정·삭제 대상이다. */
  pending: { kind: 'create' | 'edit' | 'delete'; id: number | null } | null;
  /** 성공 안내. */
  notice: string;
  /** 입력창에 붙지 않는 실패 안내(삭제, 이미 삭제된 댓글). */
  error: string;
}

const initial = (subject: string | null): WriteState => ({
  subject,
  draft: freshInput(''),
  edit: null,
  discard: null,
  confirming: null,
  pending: null,
  notice: '',
  error: '',
});

/** 어느 쓰기든 문구가 같은 거부. 나머지는 쓰기마다 따로 정한다. */
const REFUSED_TEXT: Partial<Record<WriteFailure, string>> = {
  notSaved: COMMENT_TEXT.notSaved,
  cookieBlocked: COMMON_TEXT.csrfUnavailable,
  renewed: COMMENT_TEXT.renewed,
  invalid: COMMENT_TEXT.invalid,
  forbidden: COMMENT_TEXT.forbidden,
};

/** 작성창을 보여 준 인증 세대와 그 세대의 회원. 둘을 묶어 다뤄 다른 세대의 회원 ID가 섞이지 않게 한다(FE-D189 (2)). */
export interface CommentAuthor {
  epoch: number;
  memberId: number;
}

interface CommentWriteEvents {
  onBroadcastNotFound: () => void;
  /**
   * 작성이 회원 불일치로 거부됐다. 그 세대의 인증을 끝냈으면 true를 돌려준다(FE-D190 (2)).
   * 작성 주체가 그대로면 화면을 떠난 뒤에도 불린다.
   */
  onMemberMismatch: (epoch: number) => boolean;
}

const isDirty = (edit: WriteState['edit']) => edit !== null && edit.text !== edit.comment.content;


/**
 * 댓글 작성·수정·삭제의 실행과 상태(FE-D182~FE-D186).
 *
 * - 쓰기는 댓글 영역에서 한 번에 한 건이다. 화면이 다시 그려지기 전의 두 번째 실행도 lock이 막는다.
 * - 인증 세대·회원이 바뀌거나 화면을 떠나면 lock을 비운다. 그 뒤에 끝난 이전 요청은 자기 lock이 아니므로
 *   입력·목록·안내뿐 아니라 잠금 해제와 진행 표시도 건드리지 않는다. 서버의 저장이 취소됐다고 보지도 않는다.
 *   예외는 작성의 회원 불일치 알림이다. 작성 주체가 그대로면 화면을 떠난 뒤에도 공통 인증에 알린다(FE-D190 (2)).
 * - 어떤 실패도 자동으로 다시 보내지 않는다.
 * - 성공한 쓰기는 그 방송의 댓글 캐시에 반영한다(RF-D023 (6), DQ3). 화면을 떠난 뒤 끝난 쓰기는 작성 주체(인증 세대·회원)가
 *   그대로일 때만 반영하되(DQ5 보완 (4)), 본문을 쓰지 않고 비활성 페이지 캐시를 지우고 보는 화면이 다시 조회하게 한다(RF-D027). 세대가 바뀐 뒤 끝난 session 요청은 공통 Client가 취소로 바꾸므로(FE-D011) 성공 응답을 받은
 *   동기 구간에서 주체를 확인하고 바로 반영한다. 반영 사이에 기다리는 구간이 없다.
 *
 * author가 null이면 쓸 수 없는 상태(비로그인·확인 중)다.
 */
export function useCommentWrites(
  client: ApiClient,
  broadcastId: number,
  author: CommentAuthor | null,
  list: CommentListView,
  { onBroadcastNotFound, onMemberMismatch }: CommentWriteEvents,
) {
  const subject = author === null ? null : `${author.epoch}:${author.memberId}`;
  const queryClient = useQueryClient();
  const [state, setState] = useState(() => initial(subject));
  /** 회원 불일치로 인증을 끝냈다. 인증이 끝난 뒤에 보일 안내라 subject와 함께 버리지 않고 다시 로그인하면 지운다(FE-D190 (4)). */
  const [mismatched, setMismatched] = useState(false);
  if (state.subject !== subject) {
    setState(initial(subject));
    if (subject !== null) setMismatched(false);
  }
  const lock = useRef<object | null>(null);
  /** 지금 화면의 작성 주체. 화면이 정리돼도 마지막 값이 남는다. */
  const currentSubject = useRef(subject);
  useLayoutEffect(() => {
    currentSubject.current = subject;
  });
  useLayoutEffect(
    () => () => {
      lock.current = null;
    },
    [client, broadcastId, subject],
  );

  const patch = (change: Partial<WriteState>) => setState((current) => ({ ...current, ...change }));
  const { draft, edit, discard, pending } = state;

  /**
   * @param onCommittedAway 화면을 떠났거나 lock을 잃은 뒤 끝난 성공의 캐시 반영. 작성 주체가 그대로일 때만 부른다.
   */
  function run<T>(
    next: NonNullable<WriteState['pending']>,
    request: () => Promise<T>,
    onSaved: (value: T) => void,
    onFailed: (failure: WriteFailure) => void,
    onCommittedAway: (value: T) => void,
  ) {
    if (subject === null || lock.current !== null) return;
    const mine = {};
    const mySubject = subject;
    lock.current = mine;
    // 다시 보내는 입력의 이전 실패 안내는 지운다. 다른 입력의 안내는 남긴다
    setState((current) => ({
      ...current,
      pending: next,
      discard: null,
      confirming: null,
      notice: '',
      error: '',
      draft: next.kind === 'create' ? freshInput(current.draft.text) : current.draft,
      edit: next.kind === 'edit' && current.edit !== null ? { ...current.edit, ...freshInput(current.edit.text) } : current.edit,
    }));
    const settle = (apply: () => void) => {
      if (lock.current !== mine) return;
      lock.current = null;
      patch({ pending: null });
      apply();
    };
    request().then(
      (value) => {
        if (lock.current !== mine) {
          if (currentSubject.current === mySubject) onCommittedAway(value);
          return;
        }
        settle(() => onSaved(value));
      },
      (error: unknown) =>
        settle(() => {
          const failure = classifyWriteFailure(error);
          if (failure === 'broadcastGone') onBroadcastNotFound();
          else if (failure !== 'canceled') onFailed(failure);
        }),
    );
  }

  const create = (content: string, discardAgreed: boolean) => {
    if (author === null) return;
    const leavesPage = list.targetPage > 1;
    if (leavesPage && isDirty(edit) && !discardAgreed) {
      if (lock.current === null) patch({ discard: { kind: 'create' } });
      return;
    }
    // 동의한 시점의 수정 내용. 쓰기를 기다리는 동안에는 새 수정창을 열 수 없어, 글이 같으면 그때의 수정 그대로다
    const agreedText = discardAgreed ? edit?.text : undefined;
    const mySubject = subject;
    let reported = false;
    run(
      { kind: 'create', id: null },
      () =>
        createComment(client, broadcastId, author.memberId, content).catch((error: unknown) => {
          // 인증 전환 알림은 화면 수명과 따로 둔다. 화면을 떠나 아래 결과 처리가 생략돼도, 작성 주체가 그대로면 알린다(FE-D190 (2))
          if (classifyWriteFailure(error) === 'memberMismatch' && currentSubject.current === mySubject) reported = onMemberMismatch(author.epoch);
          throw error;
        }),
      () => {
        setState((current) => ({
          ...current,
          draft: freshInput(''),
          // 등록을 기다리는 동안 새로 고친 내용은 동의받지 않았으므로 버리지 않는다
          edit: leavesPage && (!isDirty(current.edit) || current.edit?.text === agreedText) ? null : current.edit,
          notice: COMMENT_TEXT.created,
        }));
        dropInactivePages(queryClient, broadcastId);
        list.goTo(1);
      },
      (failure) => {
        if (failure === 'memberMismatch') {
          if (reported) setMismatched(true);
          return;
        }
        const refused = REFUSED_TEXT[failure];
        setState((current) => ({ ...current, draft: { ...current.draft, ...refusedWith(failure, refused ?? COMMENT_TEXT.createUnknown) } }));
        if (refused === undefined) list.goTo(1);
      },
      () => settleAwayWrite(queryClient, broadcastId),
    );
  };

  const save = (content: string) => {
    if (edit === null) return;
    const { id } = edit.comment;
    // 저장하는 동안 떠난 화면의 쓰기가 끝나면 이 응답이 마지막 커밋이라는 보장이 없다(RF-D027)
    const startMark = readWriteMark(queryClient, broadcastId);
    const fail = (failure: WriteFailure, error: string) =>
      setState((current) => ({ ...current, edit: current.edit && { ...current.edit, ...refusedWith(failure, error) } }));
    run(
      { kind: 'edit', id },
      () => updateComment(client, broadcastId, id, content),
      (saved) => {
        patch({ edit: null, notice: COMMENT_TEXT.updated });
        list.replace(saved, startMark);
      },
      (failure) => {
        const refused = REFUSED_TEXT[failure];
        if (refused !== undefined) return fail(failure, refused);
        if (failure === 'commentGone') patch({ edit: null, error: COMMENT_TEXT.commentGone });
        else fail(failure, failure === 'conflict' ? COMMENT_TEXT.editConflict : COMMENT_TEXT.editUnknown);
        list.reloadAfterWrite();
      },
      () => settleAwayWrite(queryClient, broadcastId),
    );
  };

  const remove = (id: number) =>
    run(
      { kind: 'delete', id },
      () => deleteComment(client, broadcastId, id),
      () => {
        patch({ notice: COMMENT_TEXT.deleted });
        dropInactivePages(queryClient, broadcastId);
        list.reloadAfterWrite();
      },
      (failure) => {
        const refused = REFUSED_TEXT[failure];
        if (refused !== undefined) return patch({ error: refused });
        patch({
          error: failure === 'commentGone' ? COMMENT_TEXT.commentGone : failure === 'conflict' ? COMMENT_TEXT.deleteConflict : COMMENT_TEXT.deleteUnknown,
        });
        list.reloadAfterWrite();
      },
      () => settleAwayWrite(queryClient, broadcastId),
    );

  /** 수정창을 닫거나 바꾸는 일. 호출하는 쪽이 고친 내용을 버려도 되는지 먼저 확인한다. */
  const leaveEdit = (action: Exclude<DiscardAction, { kind: 'create' }>) => {
    const comment = action.kind === 'edit' ? list.shown?.items.find(({ id }) => id === action.id) : undefined;
    patch({
      // 확인받는 사이 목록에서 사라졌으면 열 댓글이 없다. 쓰던 수정창은 이미 버리기로 했으므로 닫는다
      edit: comment === undefined ? null : { comment, ...freshInput(comment.content) },
      discard: null,
      confirming: null,
      notice: '',
      error: '',
    });
    if (action.kind === 'page') list.goTo(action.page);
  };
  const guarded = (action: Exclude<DiscardAction, { kind: 'create' }>) => (isDirty(edit) ? patch({ discard: action }) : leaveEdit(action));

  /** 수정창이 열린 채 쓰기를 기다리는 동안에는 옮기지 않는다. 결과에 따라 수정 내용을 남길지 정해야 한다. */
  const pageLocked = pending !== null && edit !== null;
  return {
    ...state,
    /** 회원 불일치로 등록하지 못하고 로그아웃 상태가 됐다. */
    memberMismatch: subject === null && mismatched,
    pageLocked,
    setDraft: (text: string) => patch({ draft: withText(draft, text) }),
    create: (content: string) => create(content, false),
    /** 다른 쓰기를 기다리는 동안에는 새 수정창을 열지 않는다. */
    startEdit: (comment: Comment) => pending === null && guarded({ kind: 'edit', id: comment.id }),
    setEditText: (text: string) => edit !== null && patch({ edit: { ...edit, ...withText(edit, text) } }),
    save,
    cancelEdit: () => pending?.kind !== 'edit' && guarded({ kind: 'close' }),
    askDelete: (id: number) => pending === null && patch({ confirming: id }),
    cancelDelete: () => patch({ confirming: null }),
    remove,
    goTo: (page: number) => !pageLocked && guarded({ kind: 'page', page }),
    refresh: () => {
      patch({ notice: '', error: '' });
      list.reload();
    },
    keepEditing: () => patch({ discard: null }),
    discardEdit: () => {
      if (discard?.kind === 'create') {
        const { content, problem } = checkCommentContent(draft.text);
        if (problem === null) create(content, true);
        else patch({ discard: null });
      } else if (discard !== null) leaveEdit(discard);
    },
  };
}

export type CommentWrites = ReturnType<typeof useCommentWrites>;
