package com.cyxy.utils;

import com.cyxy.exception.CYXYException;
import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeUtility;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 网易 163 IMAP 客户端工具。
 * 核心避坑点：
 * 1) 163 IMAP 登录后必须发送 RFC 2971 IMAP ID 命令，否则会报 "Unsafe Login" 拒绝 SELECT INBOX。
 * 2) 同步解析 MIME 树时只读取文本正文与附件元信息（不调用附件的 getInputStream），零磁盘与带宽浪费。
 * 3) 按需下载附件时按完全一致的 DFS 遍历顺序定位 partIndex，流式直传 HttpServletResponse。
 */
@Slf4j
@Component
public class ImapClientHelper {

    public static final ZoneId BEIJING_ZONE = ZoneId.of("Asia/Shanghai");

    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public ImapClientHelper(
            @Value("${cyxy.mail.connect-timeout-ms:10000}") int connectTimeoutMs,
            @Value("${cyxy.mail.read-timeout-ms:20000}") int readTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    /** 建立 IMAPS 连接并自动发送 163 要求的 IMAP ID */
    public Store connect(String host, int port, String email, String authCode) throws MessagingException {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", host);
        props.put("mail.imaps.port", String.valueOf(port));
        props.put("mail.imaps.ssl.enable", "true");
        props.put("mail.imaps.connectiontimeout", String.valueOf(connectTimeoutMs));
        props.put("mail.imaps.timeout", String.valueOf(readTimeoutMs));
        props.put("mail.imaps.writetimeout", String.valueOf(readTimeoutMs));
        // 避免大型邮件部分解析失败导致整封中断
        props.put("mail.mime.ignoreunknownencoding", "true");
        props.put("mail.mime.decodetext.strict", "false");

        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(host, port, email, authCode);

        // 网易 163 必做：发送客户端 ID，防止 Unsafe Login
        if (store instanceof IMAPStore imapStore) {
            Map<String, String> clientId = new LinkedHashMap<>();
            clientId.put("name", "cyxy-mail");
            clientId.put("version", "1.0.0");
            clientId.put("vendor", "cyxy");
            try {
                imapStore.id(clientId);
            } catch (MessagingException e) {
                log.warn("发送 IMAP ID 失败（非 163 服务器可忽略）：{}", e.getMessage());
            }
        }
        return store;
    }

    /** 打开指定文件夹（确保支持 UIDFolder） */
    public IMAPFolder openFolder(Store store, String folderName, int mode) throws MessagingException {
        String target = (folderName == null || folderName.isBlank()) ? "INBOX" : folderName.trim();
        Folder folder = store.getFolder(target);
        if (!folder.exists()) {
            throw new CYXYException(400, "邮箱文件夹不存在：" + target);
        }
        folder.open(mode);
        if (!(folder instanceof IMAPFolder imapFolder)) {
            folder.close(false);
            throw new CYXYException(500, "当前邮箱协议不支持 IMAP UIDFolder");
        }
        return imapFolder;
    }

    /** 安全关闭文件夹与连接 */
    public void closeQuietly(Folder folder, Store store) {
        if (folder != null) {
            try {
                if (folder.isOpen()) {
                    folder.close(false);
                }
            } catch (Exception ignored) {
            }
        }
        if (store != null) {
            try {
                if (store.isConnected()) {
                    store.close();
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 提取发件人（显示名 + 邮箱地址） */
    public SenderInfo extractSender(Message msg) {
        try {
            Address[] froms = msg.getFrom();
            if (froms != null && froms.length > 0) {
                if (froms[0] instanceof InternetAddress ia) {
                    String addr = ia.getAddress() == null ? "" : ia.getAddress().trim();
                    String personal = decodeTextSafe(ia.getPersonal());
                    return new SenderInfo(personal.isBlank() ? addr : personal, addr);
                }
                String raw = decodeTextSafe(froms[0].toString());
                return new SenderInfo(raw, raw);
            }
        } catch (Exception e) {
            log.debug("解析发件人失败：{}", e.getMessage());
        }
        return new SenderInfo("未知发件人", "");
    }

    /** 提取收件人列表（逗号拼接） */
    public String extractRecipients(Message msg) {
        try {
            Address[] tos = msg.getRecipients(Message.RecipientType.TO);
            if (tos == null || tos.length == 0) {
                return "";
            }
            List<String> list = new ArrayList<>();
            for (Address a : tos) {
                if (a instanceof InternetAddress ia && ia.getAddress() != null) {
                    list.add(ia.getAddress().trim());
                } else {
                    list.add(decodeTextSafe(a.toString()));
                }
            }
            String joined = String.join(", ", list);
            return joined.length() > 500 ? joined.substring(0, 500) : joined;
        } catch (Exception e) {
            return "";
        }
    }

    /** 解析邮件正文（HTML/纯文本）与附件元信息（不下载附件字节） */
    public ParsedContent parseContent(Message msg) throws MessagingException, IOException {
        StringBuilder htmlBuf = new StringBuilder();
        StringBuilder textBuf = new StringBuilder();
        List<AttachmentMeta> attachments = new ArrayList<>();
        AtomicInteger attachIdx = new AtomicInteger(0);
        walkPart(msg, htmlBuf, textBuf, attachments, attachIdx);

        String html = htmlBuf.isEmpty() ? null : htmlBuf.toString();
        String text = textBuf.isEmpty() ? null : textBuf.toString();
        String snippet = buildSnippet(text, html);
        return new ParsedContent(html, text, snippet, attachments);
    }

    private void walkPart(Part part,
                          StringBuilder htmlBuf,
                          StringBuilder textBuf,
                          List<AttachmentMeta> attachments,
                          AtomicInteger attachIdx) throws MessagingException, IOException {
        String disposition = part.getDisposition();
        String rawFileName = part.getFileName();
        boolean isAttachment = Part.ATTACHMENT.equalsIgnoreCase(disposition)
                || (rawFileName != null && !rawFileName.isBlank() && !part.isMimeType("text/*"));

        if (isAttachment) {
            String decodedName = decodeTextSafe(rawFileName);
            if (decodedName.isBlank()) {
                decodedName = "attachment-" + (attachIdx.get() + 1);
            }
            String contentType = stripContentType(part.getContentType());
            long size = Math.max(0L, part.getSize());
            attachments.add(new AttachmentMeta(attachIdx.getAndIncrement(), decodedName, contentType, size));
            return;
        }

        if (part.isMimeType("text/plain")) {
            Object content = part.getContent();
            if (content != null) {
                if (!textBuf.isEmpty()) textBuf.append("\n");
                textBuf.append(content.toString());
            }
        } else if (part.isMimeType("text/html")) {
            Object content = part.getContent();
            if (content != null) {
                if (!htmlBuf.isEmpty()) htmlBuf.append("\n");
                htmlBuf.append(content.toString());
            }
        } else if (part.isMimeType("multipart/*")) {
            Object content = part.getContent();
            if (content instanceof Multipart mp) {
                int count = mp.getCount();
                for (int i = 0; i < count; i++) {
                    BodyPart bp = mp.getBodyPart(i);
                    walkPart(bp, htmlBuf, textBuf, attachments, attachIdx);
                }
            }
        } else if (part.isMimeType("message/rfc822")) {
            Object content = part.getContent();
            if (content instanceof Part nested) {
                walkPart(nested, htmlBuf, textBuf, attachments, attachIdx);
            }
        }
    }

    /** 按需流式下载指定 UID 邮件的第 targetPartIndex 个附件 */
    public void streamAttachment(String host,
                                 int port,
                                 String email,
                                 String authCode,
                                 String folderName,
                                 long imapUid,
                                 int targetPartIndex,
                                 OutputStream out) {
        Store store = null;
        IMAPFolder folder = null;
        try {
            store = connect(host, port, email, authCode);
            folder = openFolder(store, folderName, Folder.READ_ONLY);
            Message msg = folder.getMessageByUID(imapUid);
            if (msg == null) {
                throw new CYXYException(500, "原邮件在 163 邮箱中已不存在，无法下载附件");
            }
            Part found = findAttachmentPart(msg, targetPartIndex, new AtomicInteger(0));
            if (found == null) {
                throw new CYXYException(500, "未能在原邮件中定位到该附件，可能原邮件结构已变更");
            }
            try (InputStream in = found.getInputStream()) {
                in.transferTo(out);
                out.flush();
            }
        } catch (CYXYException e) {
            throw e;
        } catch (Exception e) {
            throw new CYXYException(500, "从 163 邮箱拉取附件失败：" + e.getMessage());
        } finally {
            closeQuietly(folder, store);
        }
    }

    private Part findAttachmentPart(Part part, int targetIdx, AtomicInteger currentIdx)
            throws MessagingException, IOException {
        String disposition = part.getDisposition();
        String rawFileName = part.getFileName();
        boolean isAttachment = Part.ATTACHMENT.equalsIgnoreCase(disposition)
                || (rawFileName != null && !rawFileName.isBlank() && !part.isMimeType("text/*"));

        if (isAttachment) {
            if (currentIdx.getAndIncrement() == targetIdx) {
                return part;
            }
            return null;
        }
        if (part.isMimeType("multipart/*")) {
            Object content = part.getContent();
            if (content instanceof Multipart mp) {
                for (int i = 0; i < mp.getCount(); i++) {
                    Part found = findAttachmentPart(mp.getBodyPart(i), targetIdx, currentIdx);
                    if (found != null) return found;
                }
            }
        } else if (part.isMimeType("message/rfc822")) {
            Object content = part.getContent();
            if (content instanceof Part nested) {
                return findAttachmentPart(nested, targetIdx, currentIdx);
            }
        }
        return null;
    }

    /** 批量在 163 服务器上将指定 UID 列表标记为 \Seen（已读） */
    public void markSeenOnRemote(String host,
                                 int port,
                                 String email,
                                 String authCode,
                                 String folderName,
                                 List<Long> imapUids) throws MessagingException {
        if (imapUids == null || imapUids.isEmpty()) {
            return;
        }
        Store store = null;
        IMAPFolder folder = null;
        try {
            store = connect(host, port, email, authCode);
            folder = openFolder(store, folderName, Folder.READ_WRITE);
            long[] uidArray = imapUids.stream().mapToLong(Long::longValue).toArray();
            Message[] msgs = folder.getMessagesByUID(uidArray);
            List<Message> valid = new ArrayList<>();
            for (Message m : msgs) {
                if (m != null) {
                    valid.add(m);
                }
            }
            if (!valid.isEmpty()) {
                folder.setFlags(valid.toArray(new Message[0]), new Flags(Flags.Flag.SEEN), true);
            }
        } finally {
            closeQuietly(folder, store);
        }
    }

    public static LocalDateTime toBeijingDateTime(Date date) {
        if (date == null) {
            return LocalDateTime.now(BEIJING_ZONE);
        }
        return LocalDateTime.ofInstant(date.toInstant(), BEIJING_ZONE);
    }

    public static String decodeTextSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        try {
            return MimeUtility.decodeText(raw).trim();
        } catch (Exception e) {
            return raw.trim();
        }
    }

    private static String stripContentType(String ct) {
        if (ct == null || ct.isBlank()) {
            return "application/octet-stream";
        }
        int semi = ct.indexOf(';');
        String base = semi > 0 ? ct.substring(0, semi) : ct;
        return base.trim();
    }

    private static String buildSnippet(String text, String html) {
        String source = (text != null && !text.isBlank()) ? text : html;
        if (source == null || source.isBlank()) {
            return "";
        }
        // 去除 style/script 块、HTML 标签与常见邮件模板占位符（如 UPS 的 ##varLangText1##），压缩空白
        String cleaned = source
                .replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
                .replaceAll("(?s)<[^>]+>", " ")
                .replaceAll("##[^#\\s]{1,64}##", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("(?:\\s*\\|\\s*){2,}", " ")
                .replaceAll("^\\s*[|\\-–—]+\\s*", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.length() > 260) {
            return cleaned.substring(0, 260) + "...";
        }
        return cleaned;
    }

    public static String encodeDownloadFileName(String fileName) {
        String safe = (fileName == null || fileName.isBlank()) ? "attachment" : fileName;
        return java.net.URLEncoder.encode(safe, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public record SenderInfo(String name, String address) {
    }

    public record AttachmentMeta(int partIndex, String fileName, String contentType, long fileSize) {
    }

    public record ParsedContent(String html, String text, String snippet, List<AttachmentMeta> attachments) {
    }
}
