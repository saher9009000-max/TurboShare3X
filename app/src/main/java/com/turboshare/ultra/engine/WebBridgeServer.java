package com.turboshare.ultra.engine;

import android.content.Context;
import android.net.Uri;

import com.turboshare.ultra.data.TransferDatabaseHelper;
import com.turboshare.ultra.model.ContentCategory;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.model.TransferRecord;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * خادم جسر الويب المدمج (Web Bridge HTTP Server) على المنفذ 49335:
 * يتيح لأي كمبيوتر (Windows / Mac / Linux) أو آيفون أو أي هاتف فتح الرابط في المتصفح
 * لتحميل التطبيقات والصور والأغاني وملفات PDF والأحجام الكبيرة المحددة أو إرسال ملفات ضخمة للهاتف مباشرةً.
 */
public class WebBridgeServer {

    public static final int WEB_BRIDGE_PORT = 49335;

    public interface WebBridgeEventListener {
        void onWebFileReceived(String fileName, long sizeBytes);
    }

    private final Context appContext;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private volatile WebBridgeEventListener eventListener;

    public WebBridgeServer(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void setEventListener(WebBridgeEventListener listener) {
        this.eventListener = listener;
    }

    public boolean isRunning() {
        return running.get();
    }

    public synchronized boolean startServer() {
        if (running.get()) {
            return true;
        }
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(WEB_BRIDGE_PORT));
            running.set(true);

            clientPool.execute(() -> {
                while (running.get() && serverSocket != null && !serverSocket.isClosed()) {
                    try {
                        Socket client = serverSocket.accept();
                        client.setTcpNoDelay(true);
                        client.setSendBufferSize(2 * 1024 * 1024);
                        client.setReceiveBufferSize(2 * 1024 * 1024);
                        clientPool.execute(() -> handleHttpClient(client));
                    } catch (Exception ignored) {
                    }
                }
            });
            return true;
        } catch (Exception e) {
            running.set(false);
            return false;
        }
    }

    public synchronized void stopServer() {
        running.set(false);
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Exception ignored) {
            }
            serverSocket = null;
        }
    }

    private void handleHttpClient(Socket client) {
        try (Socket sock = client;
             BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 65536);
             BufferedOutputStream out = new BufferedOutputStream(sock.getOutputStream(), 65536)) {

            String requestLine = readAsciiLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                return;
            }
            String method = parts[0];
            String rawPath = parts[1];

            long contentLength = 0L;
            String incomingFileName = "uploaded_file.bin";

            String headerLine;
            while ((headerLine = readAsciiLine(in)) != null && !headerLine.isEmpty()) {
                String lower = headerLine.toLowerCase();
                if (lower.startsWith("content-length:")) {
                    contentLength = Long.parseLong(headerLine.substring(15).trim());
                } else if (lower.startsWith("x-file-name:")) {
                    String encoded = headerLine.substring(12).trim();
                    incomingFileName = URLDecoder.decode(encoded, "UTF-8");
                }
            }

            if ("GET".equalsIgnoreCase(method) && (rawPath.equals("/") || rawPath.equals("/index.html"))) {
                servePortalHtml(out);
            } else if ("GET".equalsIgnoreCase(method) && rawPath.startsWith("/download/")) {
                int idx = Integer.parseInt(rawPath.substring("/download/".length()).split("\\?")[0]);
                serveSelectedItemDownload(out, idx);
            } else if ("POST".equalsIgnoreCase(method) && rawPath.startsWith("/upload")) {
                receiveRawBinaryUpload(in, out, incomingFileName, contentLength);
            } else {
                writeSimpleResponse(out, "404 Not Found", "text/plain; charset=utf-8", "404 Not Found");
            }
        } catch (Exception ignored) {
        }
    }

    private void servePortalHtml(OutputStream out) throws Exception {
        List<ShareableItem> items = SelectionBasket.getInstance().snapshotItems();
        String deviceName = ThemePreferences.getDeviceNickname(appContext);

        StringBuilder listHtml = new StringBuilder();
        if (items.isEmpty()) {
            listHtml.append("<div class='empty'>لم يتم تحديد ملفات للإرسال من الهاتف بعد. حدد تطبيقات أو صوراً أو أغاني أو PDF من التطبيق ثم حدّث هذه الصفحة، أو ارفع ملفاً من جهازك للهاتف أدناه.</div>");
        } else {
            for (int i = 0; i < items.size(); i++) {
                ShareableItem item = items.get(i);
                listHtml.append("<div class='item'>")
                        .append("<div><div class='title'>").append(escapeHtml(item.getTitle())).append("</div>")
                        .append("<div class='sub'>").append(escapeHtml(item.getCategory().getArabicTitle()))
                        .append(" • ").append(FileFormatUtils.formatSize(item.getSizeBytes())).append("</div></div>")
                        .append("<a class='btn' href='/download/").append(i).append("'>تحميل 3X</a>")
                        .append("</div>");
            }
        }

        String html = "<!DOCTYPE html><html lang='ar' dir='rtl'><head><meta charset='utf-8'/>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'/>"
                + "<title>توربو شير 3X - جسر المتصفح السريع</title>"
                + "<style>"
                + "body{margin:0;font-family:system-ui,-apple-system,sans-serif;background:#0B0F14;color:#F1F5F9;padding:20px;}"
                + ".box{max-width:680px;margin:0 auto;}"
                + ".hero{background:linear-gradient(135deg,#064E3B,#0E7490);padding:22px;border-radius:18px;margin-bottom:16px;}"
                + "h1{margin:0 0 6px;font-size:22px;}p{margin:0;color:#CCFBF1;font-size:14px;}"
                + ".card{background:#131A22;border:1px solid #22303F;border-radius:16px;padding:18px;margin-bottom:16px;}"
                + ".item{display:flex;justify-content:space-between;align-items:center;padding:12px 0;border-bottom:1px solid #1E293B;gap:12px;}"
                + ".item:last-child{border-bottom:none;}"
                + ".title{font-weight:700;font-size:15px;}.sub{color:#94A3B8;font-size:12.5px;margin-top:3px;}"
                + ".btn{background:#06B6D4;color:#061318;text-decoration:none;font-weight:700;padding:10px 16px;border-radius:12px;border:none;cursor:pointer;white-space:nowrap;}"
                + ".empty{color:#94A3B8;font-size:14px;line-height:1.6;}"
                + "input[type=file]{margin:12px 0;color:#CBD5E1;width:100%;}"
                + "#prog{margin-top:10px;color:#34D399;font-weight:700;font-size:13.5px;}"
                + "</style></head><body><div class='box'>"
                + "<div class='hero'><h1>⚡ توربو شير 3X — " + escapeHtml(deviceName) + "</h1>"
                + "<p>نقل مباشر بأقصى سرعة الشبكة المحلية بين الهاتف والكمبيوتر أو الآيفون</p></div>"
                + "<div class='card'><h3>📥 الملفات والتطبيقات المشاركة من الهاتف (" + items.size() + ")</h3>"
                + listHtml + "</div>"
                + "<div class='card'><h3>📤 إرسال ملفات كبيرة من هذا الجهاز إلى الهاتف</h3>"
                + "<input type='file' id='fInput' multiple />"
                + "<button class='btn' onclick='uploadFiles()'>إرسال فائق السرعة للهاتف</button>"
                + "<div id='prog'></div></div></div>"
                + "<script>"
                + "async function uploadFiles(){"
                + "const files=document.getElementById('fInput').files;"
                + "const prog=document.getElementById('prog');"
                + "if(!files.length){prog.textContent='اختر ملفاً أولاً';return;}"
                + "for(let i=0;i<files.length;i++){"
                + "const f=files[i];prog.textContent='جارٍ إرسال '+f.name+' ('+(i+1)+'/'+files.length+')...';"
                + "await fetch('/upload',{method:'POST',headers:{'X-File-Name':encodeURIComponent(f.name)},body:f});"
                + "}"
                + "prog.textContent='✅ تم إرسال جميع الملفات إلى مجلد TurboShare3X في الهاتف بنجاح!';"
                + "}</script></body></html>";

        writeSimpleResponse(out, "200 OK", "text/html; charset=utf-8", html);
    }

    private void serveSelectedItemDownload(OutputStream out, int index) throws Exception {
        List<ShareableItem> items = SelectionBasket.getInstance().snapshotItems();
        if (index < 0 || index >= items.size()) {
            writeSimpleResponse(out, "404 Not Found", "text/plain; charset=utf-8", "File not found");
            return;
        }
        ShareableItem item = items.get(index);
        long size = item.getSizeBytes();
        String safeName = item.getFileName().replace("\"", "_");

        String headers = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + item.getMimeType() + "\r\n"
                + (size > 0 ? ("Content-Length: " + size + "\r\n") : "")
                + "Content-Disposition: attachment; filename=\"" + safeName + "\"\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8));

        byte[] buffer = new byte[256 * 1024];
        if (item.getFilePath() != null && new File(item.getFilePath()).canRead()) {
            try (InputStream fis = new FileInputStream(item.getFilePath())) {
                int n;
                while ((n = fis.read(buffer)) >= 0) {
                    out.write(buffer, 0, n);
                }
            }
        } else if (item.getContentUri() != null) {
            try (InputStream is = appContext.getContentResolver().openInputStream(item.getContentUri())) {
                if (is != null) {
                    int n;
                    while ((n = is.read(buffer)) >= 0) {
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
        out.flush();
    }

    private void receiveRawBinaryUpload(
            InputStream in,
            OutputStream out,
            String rawFileName,
            long contentLength
    ) throws Exception {
        String cleanName = rawFileName.replaceAll("[\\\\/:*?\"<>|]", "_");
        ContentCategory cat = ContentCategory.fromFileName(cleanName, contentLength);
        File dir = FileFormatUtils.getReceiveDirectory(appContext, cat.getFolderName());
        File dest = new File(dir, System.currentTimeMillis() + "_" + cleanName);

        long startMs = System.currentTimeMillis();
        long remaining = contentLength;
        byte[] buf = new byte[256 * 1024];

        try (FileOutputStream fos = new FileOutputStream(dest)) {
            while (remaining > 0) {
                int read = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (read < 0) {
                    break;
                }
                fos.write(buf, 0, read);
                remaining -= read;
            }
            fos.flush();
        }

        long elapsedMs = Math.max(1L, System.currentTimeMillis() - startMs);
        long speedBps = (dest.length() * 1000L) / elapsedMs;

        TransferDatabaseHelper.getInstance(appContext).insertRecord(
                cleanName,
                cat.getCode(),
                dest.length(),
                speedBps,
                TransferRecord.DIR_RECEIVED,
                "جسر المتصفح WebBridge",
                dest.getAbsolutePath(),
                TransferRecord.STATUS_COMPLETED
        );

        WebBridgeEventListener l = eventListener;
        if (l != null) {
            l.onWebFileReceived(cleanName, dest.length());
        }

        writeSimpleResponse(out, "200 OK", "application/json; charset=utf-8", "{\"ok\":true}");
    }

    private void writeSimpleResponse(OutputStream out, String status, String contentType, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }

    private String readAsciiLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                continue;
            }
            if (b == '\n') {
                return sb.toString();
            }
            sb.append((char) b);
            if (sb.length() > 4096) {
                break;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private String escapeHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
