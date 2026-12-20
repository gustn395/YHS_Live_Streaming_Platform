<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" session="false" trimDirectiveWhitespaces="true" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%-- 방송 등록 폼(BC-D038~BC-D040). 검증 실패는 같은 화면을 400으로 다시 그리며 입력과 필드별 문구를 보인다. 길이·금지 문자는
     서버(BC-D024)가 판단하므로 maxlength를 두지 않는다. 출력은 모두 c:out이다. --%>
<c:set var="pageTitle" value="방송 등록"/>
<%@ include file="../layout-top.jspf" %>
<c:set var="formErrors" value="${requestScope['org.springframework.validation.BindingResult.form']}"/>
<h1>방송 등록</h1>
<form method="post" action="/manage/broadcasts" data-submit-once>
<%@ include file="../csrf-field.jspf" %>
<%-- 화면을 그린 회원(BC-D077 (2)). 제출 때 인증 주체와 비교만 하고 소유자를 정하지 않는다. --%>
<input type="hidden" name="expectedMemberId" value="<c:out value='${form.expectedMemberId}'/>">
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
  <button type="submit">등록</button>
  <a href="/manage/broadcasts">취소</a>
</form>
<script>
<%-- 제출 중 중복 클릭 방지(BC-D040). 서버 멱등성이 아니다(BC-D012). bfcache로 돌아오면 다시 쓸 수 있게 한다. --%>
(function () {
  document.querySelectorAll('form[data-submit-once]').forEach(function (form) {
    form.addEventListener('submit', function (event) {
      if (form.dataset.submitting === 'true') {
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
