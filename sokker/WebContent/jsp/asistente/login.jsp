<%@page import="com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE"%>
<%@page import="java.util.Date"%>
<%@page import="com.formulamanager.sokker.tomcat.HttpSessionListener"%>
<%@page import="org.apache.commons.lang3.StringUtils"%>
<%@page import="com.formulamanager.sokker.bo.JugadorBO"%>
<%@page import="com.formulamanager.sokker.bo.UsuarioBO"%>
<%@page import="com.formulamanager.sokker.entity.Jugador.DEMARCACION_ASISTENTE"%>
<%@page import="javax.servlet.jsp.jstl.core.Config"%>
<%@page import="org.apache.catalina.Globals"%>
<%@page import="com.formulamanager.sokker.auxiliares.Util"%>
<%@page import="java.util.Locale"%>
<%@page import="com.formulamanager.sokker.tomcat.ServletContextListener"%>
<%@page import="com.formulamanager.sokker.entity.Usuario"%>
<%@page import="com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO"%>
<%@page import="com.formulamanager.sokker.bo.AsistenteBO"%>
<%@page import="com.formulamanager.sokker.entity.Jugador.DEMARCACION"%>
<%@page import="com.formulamanager.sokker.entity.Jugador"%>
<%@page import="com.formulamanager.sokker.acciones.scanner.Scanner"%>
<%@page import="java.net.URL"%>
<%@page import="java.net.URI"%>
<%@page import="java.util.Map"%>
<%@page import="java.util.Map.Entry"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlDivision"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlButton"%>
<%@page import="java.net.URLDecoder"%>
<%@page import="java.util.Set"%>
<%@page import="java.util.ArrayList"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlAnchor"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlElement"%>
<%@page import="java.util.TreeMap"%>
<%@page import="java.util.SortedMap"%>
<%@page import="java.util.Collections"%>
<%@page import="java.util.HashMap"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlBold"%>
<%@page import="java.util.List"%>
<%@page import="com.gargoylesoftware.htmlunit.html.DomNodeList"%>
<%@page import="com.gargoylesoftware.htmlunit.html.DomNode"%>
<%@page import="java.util.Iterator"%>
<%@page import="com.gargoylesoftware.htmlunit.html.DomElement"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlSubmitInput"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlForm"%>
<%@page import="com.gargoylesoftware.htmlunit.html.HtmlPage"%>
<%@page import="com.gargoylesoftware.htmlunit.WebClient"%>
<%@ page language="java" contentType="text/html; UTF-8" pageEncoding="UTF-8"%>
<%@ taglib uri="http://java.sun.com/jsp/jstl/core" prefix="c" %>
<%@ taglib uri="http://java.sun.com/jsp/jstl/fmt" prefix="fmt" %>
<%@ taglib tagdir="/WEB-INF/tags" prefix="xtag" %>
<%@ taglib prefix="fn" uri="http://java.sun.com/jsp/jstl/functions" %>
<%@ taglib uri="/WEB-INF/mistags.tld" prefix="tags" %>

<c:if test="${empty sessionScope['javax.servlet.jsp.jstl.fmt.locale.session']}">
	<fmt:setLocale value="${pageContext.request.locale.language}" scope="session" />
</c:if>

<fmt:setBundle basename="com.formulamanager.sokker.idiomas.ApplicationResources" />

<!DOCTYPE html>
<html prefix="og: http://ogp.me/ns#">

<head>
	<script src="//cdnjs.cloudflare.com/ajax/libs/jquery/2.1.0/jquery.min.js"></script>
	<script type="text/javascript" src="${pageContext.request.contextPath}/js/ip.js.jsp?<%= new Date().getTime() %>"></script>
    <script async src="https://www.googletagmanager.com/gtag/js?id=UA-131138380-1"></script>
	<script type="text/javascript" src="${pageContext.request.contextPath}/js/util.js"></script>
	<meta http-equiv="Content-Type" content="text/html; UTF-8">
	<meta property="og:title" content="Sokker Asistente">
	<meta property="og:description" content="Nuevo asistente online para gestionar tu equipo de Sokker">
	<meta property="og:type" content="website">
	<meta property="og:image" content="https://raqueto.com${pageContext.request.contextPath}/img/sa_preview.png">
	<meta property="og:url" content="https://raqueto.com${pageContext.request.contextPath}/asistente">
	<link rel="icon" href="favicon.ico" type="image/x-icon" />
	<link href="https://fonts.googleapis.com/icon?family=Material+Icons" rel="stylesheet">
	<link rel="stylesheet" type="text/css" href="${pageContext.request.contextPath}/css/desplegable.css">
	<link rel="stylesheet" type="text/css" href="${pageContext.request.contextPath}/css/asistente.css?10">

	<meta name="viewport" content="width=device-width, initial-scale=1" />
	<meta http-equiv=”Content-Language” content=”${sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language}”/>
	<script async src="https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js?client=ca-pub-7610610063984650" crossorigin="anonymous"></script>

	<title><fmt:message key="common.sokker_asistente" /></title>
	<c:if test="${empty usuario}">
		<meta http-equiv="refresh" content="1800">
	</c:if>

	<style type="text/css">
		.icono-menu { width: 48px; height: 48px; display: inline-block; vertical-align: middle; fill: currentColor; }
		.md-48 {
			font-size: 48px;
		}
	</style>

	<!-- Global site tag (gtag.js) - Google Analytics -->
	<script>
	  window.dataLayer = window.dataLayer || [];
	  function gtag(){dataLayer.push(arguments);}
	  gtag('js', new Date());
	
	  gtag('config', 'UA-131138380-1');
	</script>
	
	<script type="text/javascript">
		function acceso_click(enlace) {
			$("#menu_principal .fin_bloque").hide();
			$("#acceso").show();
			$(".cabecera_span").removeClass("seleccionada");
			$(enlace).parent("div").addClass("seleccionada");
		}

		function registro_click(enlace) {
			$("#menu_principal .fin_bloque").hide();
			$("#registro").show();
			$(".cabecera_span").removeClass("seleccionada");
			$(enlace).parent("div").addClass("seleccionada");
		}
	
		function recuperar_click(enlace) {
			$("#menu_principal .fin_bloque").hide();
			$("#recuperar").show();
			$(".cabecera_span").removeClass("seleccionada");
			$(enlace).parent("div").addClass("seleccionada");
		}

		function faq_click(enlace) {
			$("#menu_principal .fin_bloque").hide();
			$("#faq").show();
			$(".cabecera_span").removeClass("seleccionada");
			$(enlace).parent("div").addClass("seleccionada");
		}

		function mostrar_actualizando() {
			$(`<div>
					<img style="opacity: 0.8; position: fixed; top: 0; display:block; width:100%; height:100%; object-fit: cover;" src="${pageContext.request.contextPath}/img/cargando.gif"/>
					<h1 class="borde" style="position: fixed; top: 50%; left: 50%; transform: translate(-50%, -125%); color: white;"><fmt:message key="common.updating" />...</h1>
				</div>`).appendTo(document.body);
		}

		function ocultar_actualizando() {
			$("#asistente_actualizando").remove();
		}

		function form_submit(form) {
			if ($("form[name='" + form + "'] input[name='confirmed']").val() == '1') {
				mostrar_actualizando();
				return true;
			} else {
				if ($("form[name='" + form + "'] input[name='ipassword']").val() != $("form[name='" + form + "'] input[name='password2']").val()) {
					$("form[name='" + form + "'] input[name='ipassword']").select().focus();
					alert("<fmt:message key='login.passwords_error' />");
				} else {
					$("form[name='" + form + "'] input[type='submit']").attr("disabled", true);
					var data = 'ilogin=' + encodeURIComponent($("form[name='" + form + "'] input[name='ilogin']").val()) + '&ipassword=' + encodeURIComponent($("form[name='" + form + "'] input[name='ipassword']").val());
					sokkerPost('https://sokker.org/start.php?session=xml&' + data, data).done(
				        function(data) {
							$("form[name='" + form + "'] input[type='submit']").attr("disabled", false);
				        	if (data.startsWith('OK')) {
				        		$("form[name='" + form + "'] input[name='confirmed']").val('1');
								$("form[name='" + form + "'] input[type='submit']").click();
				            } else {
				            	alert('<fmt:message key="messages.login_error" var="var"/>${fn:replace(var, "'", "\\'")}');
				            }
				        } 
				    ).fail(function() {
				    	alert('<fmt:message key="messages.cors" />');
				    });
				}

				return false;
			}
		}
		
		function idioma_change() {
			location.href = '${pageContext.request.contextPath}/asistente/idioma?juveniles=${param.juveniles}&historico=${param.historico}&lang=' + $('.dropdown').attr('data-toggle');
		}
	</script>
</head>

<body>
	<c:if test="${not empty(param.mensaje)}">
		<c:if test="${param.error == 2}">
			<div class="error"><c:out value="${param.mensaje}" /></div>
		</c:if>
		<c:if test="${param.error != 2}">
			<div class="${empty param.error ? 'mensaje' : 'error'}"><fmt:message key="messages.${param.mensaje}" /></div>
		</c:if>
	</c:if>

	<%------------%>
	<%-- IDIOMA --%>
	<%------------%>
	<tags:desplegable onchange="idioma_change()" value="${fn:toUpperCase(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language)}" style="position: fixed; top: 0px; right: 260px; z-index: 3;" class_="dropdown_opacity">
		<c:forEach var="lang" items="<%= new String[] { \"EN\", \"ES\", \"FR\", \"IT\" } %>">
			<li onClick="dropdown_click(this)" data-toggle="${lang}" title="<%= Util.initCap(new Locale(((String)pageContext.getAttribute("lang"))).getDisplayLanguage()) %>">
				<img src="${pageContext.request.contextPath}/img/banderas/${lang == 'EN' ? 'GB' : lang}.png" class="margin-right"/>
			</li>
		</c:forEach>
	</tags:desplegable>

<div class="ad-layout">
	<div class="ad-sidebar ad-sidebar-left solo_pc">
		<ins class="adsbygoogle" style="display:block" data-ad-client="ca-pub-7610610063984650" data-ad-slot="1565843826" data-ad-format="auto"></ins>
		<script>(adsbygoogle = window.adsbygoogle || []).push({});</script>
	</div>
	<div class="ad-main" style="vertical-align: top; padding: 1px; text-align: center; margin: auto; max-width: 840px;">
		<div id="menu" style="display: inline-block; width: 100%; box-sizing: border-box; padding: 10px;">
			<%----------%>
			<%-- LOGO --%>
			<%----------%>
			<div class="menu" style="border-radius: 50px;">
				<div class="bloque doble" style="border-radius: 50px; padding: 10px;">
					<img src="${pageContext.request.contextPath}/img/sa.png" />
				</div>
			</div>

			<br />

			<%--------------------%>
			<%-- IDENTIFICACIÓN --%>
			<%--------------------%>
			<div id="menu_principal">
				<div class="cabecera cabecera_span seleccionada">
					&nbsp;<a href="#" onclick="javascript:acceso_click(this)"><fmt:message key="login.access" /></a>&nbsp;
				</div>
				<div class="cabecera cabecera_span">
					&nbsp;<a href="#" onclick="javascript:registro_click(this)"><fmt:message key="login.register" /></a>&nbsp;
				</div>
				<div class="cabecera cabecera_span">
					&nbsp;<a href="#" onclick="javascript:recuperar_click(this)"><fmt:message key="login.change_password" /></a>&nbsp;
				</div>
				<div class="cabecera cabecera_span">
					&nbsp;<a href="#" onclick="javascript:faq_click(this)"><fmt:message key="login.faq" /></a>&nbsp;
				</div>
				
				<%-- ACCESO --%>
				
				<div class="inicio_bloque fin_bloque doble" style="text-align: right;" id="acceso">
					<form method="post" action="${pageContext.request.contextPath}/asistente/login" onsubmit="$('input[type=submit]').prop('disabled', true);">
						<fmt:message key="common.login" /> <input type="text" name="alogin" required="required" value="<%= Util.nvl(Util.getCookie(request, "alogin")) %>"><br/>
						<fmt:message key="common.password" /> <input type="password" name="apassword" required="required"><br/>
						<input type="submit" /><br/>
					</form>
				</div>

				<%-- REGISTRO --%>

				<div class="inicio_bloque fin_bloque doble" style="text-align: right; display: none;" id="registro">
					<form name="form_registro" method="post" action="${pageContext.request.contextPath}/asistente/registro" onsubmit="return form_submit('form_registro')">
						<input type="hidden" name="confirmed">
						<fmt:message key="common.login" /> <input type="text" name="login" required="required"><br/>
						<fmt:message key="login.sokker_login" /> <input type="text" name="ilogin" required="required"><br/>
						<fmt:message key="login.sokker_password" /> <input type="password" name="ipassword" required="required"><br/>
						<fmt:message key="login.repeat_password" /> <input type="password" name="password2" required="required"><br/>
						<input type="submit" /><br/>
					</form>
				</div>

				<%-- CAMBIAR PASSWORD --%>

				<div class="inicio_bloque fin_bloque doble" style="text-align: right; display: none;" id="recuperar">
					<form name="form_cambio" method="post" action="${pageContext.request.contextPath}/asistente/cambiar_password" onsubmit="return form_submit('form_cambio')">
						<input type="hidden" name="confirmed">
						<fmt:message key="common.login" /> <input type="text" name="login" required="required"><br/>
						<fmt:message key="login.sokker_login" /> <input type="text" name="ilogin" required="required"><br/>
						<fmt:message key="login.sokker_password" /> <input type="password" name="ipassword" required="required"><br/>
						<fmt:message key="login.repeat_password" /> <input type="password" name="password2" required="required"><br/>
						<input type="submit" /><br/>
					</form>
				</div>

				<%-- FAQ --%>

				<div class="inicio_bloque fin_bloque doble" style="text-align: left; display: none;" id="faq">
					<%@include file="faq.jsp" %>
				</div>
			</div>

			<div style="opacity: 0.7; width: 100%; line-height: 1.1; margin-top: 10px; vertical-align: bottom;">
				<div style="display: inline-block; color: white; margin: 2px;" title="<%= HttpSessionListener.getActiveSessions() %> <fmt:message key="login.connected" />">
					<svg class="md-48 icono-menu" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4zm6.5-1.8c1.16.84 1.5 1.86 1.5 3.3V20h3v-2.5c0-2.1-2.75-3.5-4.5-4.3zM18 4.2c1.16.84 2 2.18 2 3.8s-.84 2.96-2 3.8c1.72-.18 3-1.75 3-3.8s-1.28-3.62-3-3.8z"/></svg>
					<div class="peque" style="margin-top: -6px;">
						<%= UsuarioBO.contar_usuarios() %> <fmt:message key="login.users" />
					</div>
				</div>
				
				<div class="boton_menu" onclick="javascript:location.href='${pageContext.request.contextPath}/asistente/estadisticasForma'">
					<svg class="md-48 icono-menu" viewBox="0 0 24 24" aria-hidden="true"><path d="M2 22h20V2L2 22zm16-2h-3v-3h3v3zm0-5h-3v-3h3v3zm-5 5h-3v-3h3v3zm0-5h-3v-3h3v3zm-5 5H5v-3h3v3z"/></svg>
					<div class="peque" style="margin-top: -6px;">
						<fmt:message key="login.statistics" />
					</div>
				</div>
				
				<div class="boton_menu" onclick="javascript:window.open('http://github.com/terri0n/sokker', '_blank', 'height='+screen.height+', width='+screen.width);">
					<svg class="md-48 icono-menu" viewBox="0 0 24 24" aria-hidden="true"><path d="m8.7 16.6-4.6-4.6 4.6-4.6L7.3 6l-6 6 6 6 1.4-1.4zm6.6 0 4.6-4.6-4.6-4.6L16.7 6l6 6-6 6-1.4-1.4z"/></svg>
					<div class="peque" style="margin-top: -6px;">
						<fmt:message key="login.source_code" />
					</div>
				</div>

				<div class="boton_menu" role="link" tabindex="0" onclick="window.open('https://play.google.com/store/apps/details?id=com.raqueto.sokkerasistente', '_blank', 'noopener')" onkeydown="if(event.key==='Enter'||event.key===' '){event.preventDefault();window.open('https://play.google.com/store/apps/details?id=com.raqueto.sokkerasistente', '_blank', 'noopener')}">
					<svg class="md-48" style="width:48px;height:48px;vertical-align:middle;display:inline-block;" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
						<!-- Google Play mark: official four-part geometry, recolored with one hue. -->
						<path fill="#FFFFFF" fill-opacity="0.85" d="M3.5 2.5C3.2 2.7 3 3.1 3 3.7v16.6c0 .6.2 1 .5 1.2l.1.1L13 12v-.2L3.6 2.5h-.1z"/>
						<path fill="#FFFFFF" fill-opacity="0.89" d="M16.2 15.2L13 12v-.2l3.2-3.2.1.1 3.8 2.2c1.1.6 1.1 1.6 0 2.2l-3.8 2.2-.1-.1z"/>
						<path fill="#FFFFFF" fill-opacity="0.39" d="M16.3 15.1L13 12 3.5 21.5c.4.4 1 .5 1.6.2l11.2-6.6z"/>
						<path fill="#FFFFFF" fill-opacity="1" d="M16.3 8.9L5.1 2.3c-.6-.4-1.2-.2-1.6.2L13 12l3.3-3.1z"/>
					</svg>
					<div class="peque" style="margin-top: -0.195em;">
						Google Play
					</div>
				</div>

				<div class="boton_menu" onclick="javascript:location.href='${pageContext.request.contextPath}/asistente/ntdb'">
					<svg class="md-48 icono-menu" viewBox="0 0 24 24" aria-hidden="true"><path d="M14.4 6 14 4H5v17h2v-7h6l.4 2H20V6h-5.6z"/></svg>
					<div class="peque" style="margin-top: -6px;">
						NTDB
					</div>
				</div>

				<div class="boton_menu" onclick="javascript:location.href='${pageContext.request.contextPath}/'">
					<svg class="md-48 icono-menu" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 18a8 8 0 1 1 0-16 8 8 0 0 1 0 16zm0-13-1.41 1.41L13.17 11H6v2h7.17l-2.58 2.59L12 17l5-5-5-5z"/></svg>
					<div class="peque" style="margin-top: -0.19em;">
						<fmt:message key="common.back" />
					</div>
				</div>
			</div>
			
			<%@include file="noticias.jsp" %>

			<!-- InArticle -->
			<br /><br />
			<ins class="adsbygoogle"
			     style="display:block; text-align:center;"
			     data-ad-layout="in-article"
			     data-ad-format="fluid"
			     data-ad-client="ca-pub-7610610063984650"
			     data-ad-slot="7009191822"></ins>
			<script>
			     (adsbygoogle = window.adsbygoogle || []).push({});
			</script>
		</div>
	</div>
	<div class="ad-sidebar ad-sidebar-right solo_pc">
		<ins class="adsbygoogle" style="display:block" data-ad-client="ca-pub-7610610063984650" data-ad-slot="1565843826" data-ad-format="auto"></ins>
		<script>(adsbygoogle = window.adsbygoogle || []).push({});</script>
	</div>
</div>
</body>
</html>
