<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" session="false" trimDirectiveWhitespaces="true" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<c:set var="pageTitle" value="관리 화면"/>
<%@ include file="layout-top.jspf" %>
<h1>관리 화면</h1>
<c:if test="${not empty result}">
  <p role="status" data-result="<c:out value='${result.code}'/>"><c:out value="${result.message}"/></p>
</c:if>
<p><a href="/manage/broadcasts">내 방송</a></p>
<%@ include file="layout-bottom.jspf" %>
