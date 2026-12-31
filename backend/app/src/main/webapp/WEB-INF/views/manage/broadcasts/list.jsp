<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" session="false" trimDirectiveWhitespaces="true" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%-- 내 방송 목록(BC-D041). 크기 20, 화면 page는 1부터. 상태는 글자로 구분하고 시각은 Asia/Seoul이다. 행마다 수정 링크(BC-D042 (5)), 방송 준비 상태면 React 스튜디오 링크(BC-D074).
     출력은 모두 c:out이다. --%>
<c:set var="pageTitle" value="내 방송"/>
<%@ include file="../layout-top.jspf" %>
<h1>내 방송</h1>
<c:if test="${not empty result}">
  <p role="status" data-result="<c:out value='${result.code}'/>"><c:out value="${result.message}"/></p>
</c:if>
<p><a href="/manage/broadcasts/new">방송 등록</a></p>
<c:choose>
  <c:when test="${beyondLastPage}">
    <p data-empty-page>이 페이지에는 방송이 없습니다. <a href="/manage/broadcasts?page=1">첫 페이지로</a></p>
  </c:when>
  <c:when test="${empty items}">
    <p data-empty-list>등록한 방송이 없습니다.</p>
  </c:when>
  <c:otherwise>
    <table>
      <thead><tr><th scope="col">제목</th><th scope="col">상태</th><th scope="col">등록 시각</th><th scope="col">관리</th></tr></thead>
      <tbody>
      <c:forEach var="item" items="${items}">
        <tr>
          <td><c:out value="${item.title}"/></td>
          <td data-status="<c:out value='${item.status}'/>"><c:out value="${item.statusLabel}"/></td>
          <td><time datetime="<c:out value='${item.createdAt}'/>"><c:out value="${item.createdAtText}"/></time></td>
          <td>
            <a href="/manage/broadcasts/<c:out value='${item.id}'/>/edit">수정</a>
            <c:if test="${item.status eq 'READY'}"><a href="/app/broadcasts/<c:out value='${item.id}'/>/studio">방송하기</a></c:if>
            <%-- BC-D076: 재연결 대기 방송은 스튜디오에서 다시 연결한다 --%>
            <c:if test="${item.status eq 'INTERRUPTED'}"><a href="/app/broadcasts/<c:out value='${item.id}'/>/studio">다시 연결</a></c:if>
            <%-- BC-D086: 진입 링크만 둔다. 녹화 상태와 삭제는 방송 상세(React)가 맡는다 --%>
            <c:if test="${item.status eq 'ENDED'}"><a href="/broadcasts/<c:out value='${item.id}'/>">녹화 관리</a></c:if>
          </td>
        </tr>
      </c:forEach>
      </tbody>
    </table>
  </c:otherwise>
</c:choose>
<nav aria-label="페이지">
  <c:if test="${hasPrevious}"><a href="/manage/broadcasts?page=<c:out value='${page - 1}'/>">이전</a></c:if>
  <c:if test="${hasNext}"><a href="/manage/broadcasts?page=<c:out value='${page + 1}'/>">다음</a></c:if>
</nav>
<%@ include file="../layout-bottom.jspf" %>
