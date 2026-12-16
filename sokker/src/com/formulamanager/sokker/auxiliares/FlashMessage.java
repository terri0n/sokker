package com.formulamanager.sokker.auxiliares;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;

/**
 * Mensajes de una sola lectura para el patrón Post/Redirect/Get.
 * Cada mensaje queda asociado a su página de destino para evitar que una
 * acción de otro módulo lo consuma accidentalmente.
 */
public final class FlashMessage {
    private static final String SESSION_KEY = FlashMessage.class.getName() + ".messages";

    private FlashMessage() {
    }

    public static void success(HttpServletRequest request, String destination, String key) {
        add(request, new Message(destination, "success", key, null));
    }

    public static void successText(HttpServletRequest request, String destination, String text) {
        add(request, new Message(destination, "success", null, text));
    }

    public static void errorKey(HttpServletRequest request, String destination, String key) {
        add(request, new Message(destination, "error", key, null));
    }

    public static void error(HttpServletRequest request, String destination, String text) {
        add(request, new Message(destination, "error", null, text));
    }

    @SuppressWarnings("unchecked")
    private static void add(HttpServletRequest request, Message message) {
        HttpSession session = request.getSession();
        synchronized (session) {
            List<Message> messages = (List<Message>) session.getAttribute(SESSION_KEY);
            if (messages == null) {
                messages = new ArrayList<Message>();
                session.setAttribute(SESSION_KEY, messages);
            }
            messages.add(message);
        }
    }

    @SuppressWarnings("unchecked")
    public static void consume(HttpServletRequest request, String destination) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }

        List<Message> consumed = new ArrayList<Message>();
        synchronized (session) {
            Object value = session.getAttribute(SESSION_KEY);
            if (!(value instanceof List<?>)) {
                return;
            }
            List<Message> messages = (List<Message>) value;
            Iterator<Message> iterator = messages.iterator();
            while (iterator.hasNext()) {
                Message message = iterator.next();
                if (destination.equals(message.getDestination())) {
                    consumed.add(message);
                    iterator.remove();
                }
            }
            if (messages.isEmpty()) {
                session.removeAttribute(SESSION_KEY);
            }
        }
        if (!consumed.isEmpty()) {
            request.setAttribute("flashMessages", consumed);
        }
    }

    public static final class Message implements Serializable {
        private static final long serialVersionUID = 1L;

        private final String destination;
        private final String type;
        private final String key;
        private final String text;

        private Message(String destination, String type, String key, String text) {
            this.destination = destination;
            this.type = type;
            this.key = key;
            this.text = text;
        }

        public String getDestination() { return destination; }
        public String getType() { return type; }
        public String getKey() { return key; }
        public String getText() { return text; }
        public boolean isRaw() { return text != null; }
    }
}
