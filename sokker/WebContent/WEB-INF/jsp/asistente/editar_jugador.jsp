<%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8"%>
<%@ taglib uri="http://java.sun.com/jsp/jstl/core" prefix="c" %>
<%@ taglib uri="http://java.sun.com/jsp/jstl/fmt" prefix="fmt" %>
<fmt:setBundle basename="com.formulamanager.sokker.idiomas.ApplicationResources" />
<div id="editar${j.pid}" class="menu sombra" style="position: absolute; display: none; text-align: center; z-index: 100">
							<div class="cabecera">
								<b>${j.nombre}</b>
							</div>
	
							<div class="fin_bloque doble editar">
								<form method="post" action="${pageContext.request.contextPath}/asistente/grabar" onsubmit="$(this).find('input[type=submit]').prop('disabled', true);">
									<input type="hidden" name="pid" value="${j.pid}" />
									
									<table style="text-align: left" class="fondo_tabla">
										<tr class="nt">
											<td><fmt:message key="skills.stamina" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'stamina', j.condicion, sessionScope.usuario.numeros, 11, j.pid <= 0)}</td><td><fmt:message key="skills.keeper" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'keeper', j.porteria, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td>
										</tr>
										<tr class="nt">
											<td><fmt:message key="skills.pace" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'pace', j.rapidez, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td><td><fmt:message key="skills.defender" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'defender', j.defensa, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td>
										</tr>
										<tr class="nt">
											<td><fmt:message key="skills.technique" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'technique', j.tecnica, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td><td><fmt:message key="skills.playmaker" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'playmaker', j.creacion, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td>
										</tr>
										<tr class="nt">
											<td><fmt:message key="skills.passing" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'passing', j.pases, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td><td><fmt:message key="skills.striker" />:</td><td>${j.desp(sessionScope['javax.servlet.jsp.jstl.fmt.locale.session'].language, 'striker', j.anotacion, sessionScope.usuario.numeros, 18, j.pid <= 0)}</td>
										</tr>
										<tr class="nt" style="background-color: transparent;">
											<td colspan="4">&nbsp;</td>
										</tr>
										<tr style="background-color: transparent;">
											<td colspan="3">
												<fmt:message key="players.assistant_position" />:
								<c:out value="${j.despDemarcacion_asistente(j.demarcacion, sessionScope.usuario)}" escapeXml="false"/>
								<br/>
								<fmt:message key="players.groups.label" />:
								<select name="groupId">
									<c:if test="${empty asignaciones_grupos_jugadores[j.pid]}"><option value="" selected disabled>—</option></c:if>
									<c:forEach items="${grupos_jugadores}" var="grupo">
										<option value="${grupo.id}" <c:if test="${asignaciones_grupos_jugadores[j.pid].id == grupo.id}">selected</c:if>><c:choose><c:when test="${not empty grupo.code}"><fmt:message key="${grupo.name}" /></c:when><c:otherwise><c:out value="${grupo.name}" /></c:otherwise></c:choose></option>
									</c:forEach>
								</select>
												<fmt:message key="common.color" />: <input type="color" name="color" value="${j.color}" />
												<label class="nt" for="fiable${j.pid}">
													<input type="checkbox" <c:out value="${j.actualizado ? 'checked' : ''}" /> id="fiable${j.pid}" name="fiable" /><fmt:message key="players.reliable" />
												</label>
											</td>
											<td>
												<label for="destacar${j.pid}">
													<input type="checkbox" <c:out value="${j.destacar ? 'checked' : ''}" /> id="destacar${j.pid}" name="destacar" /><fmt:message key="players.highlight" />
												</label>
											</td>
										</tr>
									</table>
										
									<div align="left">
										<fmt:message key="common.notes" />:<br/>
										<textarea name="notas" rows="5" style="width: 100%"><c:out value="${empty j.notas ? '' : j.notas}" escapeXml="false" /></textarea>
									</div>
			
									<input type="submit" value="<fmt:message key="common.update" />" />
								</form>
							</div>
						</div>
