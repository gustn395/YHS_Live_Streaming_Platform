import { describe, expect, it } from 'vitest';
import { isManagePath } from './managePath';

// FE-T078(FE-D089 (1)): 관리 화면(JSP) 경로는 세그먼트 경계로 판정한다
describe('isManagePath', () => {
  it.each(['/manage', '/manage/', '/manage/broadcasts', '/manage/broadcasts/1/edit', '/manage?result=saved', '/manage/x?a=1#top', '/manage#top'])(
    '%s는 관리 화면 경로다',
    (path) => {
      expect(isManagePath(path)).toBe(true);
    },
  );

  it.each(['/management', '/manage-other', '/managex/a', '/manage.jsp', '/app', '/', '/Manage', '/api/manage', '//manage', 'manage'])(
    '%s는 관리 화면 경로가 아니다',
    (path) => {
      expect(isManagePath(path)).toBe(false);
    },
  );
});
