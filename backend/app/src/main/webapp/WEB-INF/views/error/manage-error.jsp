<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" session="false" trimDirectiveWhitespaces="true" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%-- 관리 화면 공통 오류 화면(BC-D036, 409는 BC-D044 고정 문구, 예상 memberId 불일치 409는 BC-D077 (2) 고정 문구). 상태 코드는 처리기가 정한 값을 그대로 둔다. 예외 메시지 등 내부 정보는 넣지 않는다. --%>
<c:choose>
  <c:when test="${errorStatus == 403}"><c:set var="pageTitle" value="접근할 수 없습니다"/></c:when>
  <c:when test="${errorStatus == 404}"><c:set var="pageTitle" value="페이지를 찾을 수 없습니다"/></c:when>
  <c:when test="${errorStatus == 409 and errorReason == 'expected-member-mismatch'}"><c:set var="pageTitle" value="다른 계정으로 로그인되어 방송을 등록하지 않았습니다. 등록 화면을 다시 열어 주세요."/></c:when>
  <c:when test="${errorStatus == 409}"><c:set var="pageTitle" value="방송 상태가 바뀌어 요청을 처리하지 못했습니다. 다시 확인해 주세요."/></c:when>
  <c:when test="${errorStatus == 503}"><c:set var="pageTitle" value="잠시 후 다시 시도해 주세요"/></c:when>
  <c:otherwise><c:set var="pageTitle" value="요청을 처리하지 못했습니다"/></c:otherwise>
</c:choose>
<%@ include file="../manage/layout-top.jspf" %>
<section data-error-status="<c:out value='${errorStatus}'/>">
  <h1><c:out value="${pageTitle}"/></h1>
  <p><a href="/manage">관리 화면으로 돌아가기</a></p>
</section>
<%@ include file="../manage/layout-bottom.jspf" %>
