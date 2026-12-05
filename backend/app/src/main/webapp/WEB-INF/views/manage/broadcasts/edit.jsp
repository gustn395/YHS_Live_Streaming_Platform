<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" session="false" trimDirectiveWhitespaces="true" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%-- 방송 수정·삭제(BC-D042·BC-D043). 수정 폼은 제목·설명만 보내고 상태는 읽기 전용이다. 검증 실패는 같은 화면을 400으로 다시
     그린다. 길이·금지 문자는 서버(BC-D024)가 판단하므로 maxlength를 두지 않는다. 삭제 가능 여부 표시는 안내이고 판정은 서버가
     한다. 출력은 모두 c:out이다. --%>
<c:set var="pageTitle" value="방송 수정"/>
<%@ include file="../layout-top.jspf" %>
<c:set var="formErrors" value="${requestScope['org.springframework.validation.BindingResult.form']}"/>
<c:set var="editPath" value="/manage/broadcasts/${broadcast.id}/edit"/>
<c:set var="deletePath" value="/manage/broadcasts/${broadcast.id}/delete"/>
<h1>방송 수정</h1>
<p>상태: <span data-status="<c:out value='${broadcast.status}'/>"><c:out value="${broadcast.statusLabel}"/></span></p>
<form method="post" action="<c:out value='${editPath}'/>" data-submit-once>
<%@ include file="../csrf-field.jspf" %>
  <p>
    <label for="title">제목</label>
    <input type="text" id="title" name="title" required value="<c:out value='${form.title}'/>">
    <c:if test="${not empty formErrors and formErrors.hasFieldErrors('title')}">
      <span class="field-error" data-field-error="title"><c:out value="${formErrors.getFieldError('title').defaultMessage}"/></span>
    </c:if>
  </p>
  <p>
    <label for="description">설명</label>
    <textarea id="description" name="description" rows="5"><c:out value="${form.description}"/></textarea>
    <c:if test="${not empty formErrors and formErrors.hasFieldErrors('description')}">
      <span class="field-error" data-field-error="description"><c:out value="${formErrors.getFieldError('description').defaultMessage}"/></span>
    </c:if>
  </p>
  <button type="submit">저장</button>
  <a href="/manage/broadcasts">목록으로</a>
</form>
<section>
  <h2>방송 삭제</h2>
  <c:choose>
    <c:when test="${broadcast.deletable}">
      <form method="post" action="<c:out value='${deletePath}'/>" data-submit-once data-confirm-delete>
<%@ include file="../csrf-field.jspf" %>
        <button type="submit">삭제</button>
      </form>
    </c:when>
    <c:otherwise>
      <p data-delete-not-allowed>방송 중이거나 재연결 대기 중인 방송은 삭제할 수 없습니다.</p>
    </c:otherwise>
  </c:choose>
</section>
<script>
<%-- 삭제 확인(BC-D043)과 제출 중 중복 클릭 방지(BC-D040). 확인을 취소하면 제출하지 않고 버튼도 비활성화하지 않는다.
     서버 멱등성이 아니다(BC-D012). bfcache로 돌아오면 다시 쓸 수 있게 한다. --%>
(function () {
  document.querySelectorAll('form[data-submit-once]').forEach(function (form) {
    form.addEventListener('submit', function (event) {
      if (form.dataset.submitting === 'true') {
        event.preventDefault();
        return;
      }
      if (form.hasAttribute('data-confirm-delete') && !window.confirm('이 방송을 삭제할까요?')) {
        event.preventDefault();
        return;
      }
      form.dataset.submitting = 'true';
      form.querySelectorAll('button[type="submit"]').forEach(function (button) { button.disabled = true; });
    });
  });
  window.addEventListener('pageshow', function () {
    document.querySelectorAll('form[data-submit-once]').forEach(function (form) {
      delete form.dataset.submitting;
      form.querySelectorAll('button[type="submit"]').forEach(function (button) { button.disabled = false; });
    });
  });
})();
</script>
<%@ include file="../layout-bottom.jspf" %>
