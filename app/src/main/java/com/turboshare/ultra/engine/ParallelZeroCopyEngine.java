package com.turboshare.ultra.engine;

import android.content.Context;
import android.os.ParcelFileDescriptor;

import com.turboshare.ultra.data.TransferDatabaseHelper;
import com.turboshare.ultra.model.ContentCategory;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.model.TransferRecord;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * محرك النقل الفائق السرعة (Parallel Striped NIO Zero-Copy Engine - 3X Faster):
 * - يقسم الملفات الكبيرة (تطبيقات، فيديو، PDF، أرشيفات بعدة جيجابايت) إلى شرائح (Stripes) متوازية.
 * - يفتح حتى 8 قنوات TCP متزامنة بمخازن نواة موسّعة (4MB SO_SNDBUF / SO_RCVBUF) مع تعطيل Nagle (TCP_NODELAY)
 *   ووسم حزم الشبكة بأولوية التدفق الأقصى (IPTOS_THROUGHPUT).
 * - ينقل البيانات مباشرةً بين ذاكرة التخزين وبطاقة Wi-Fi في نواة لينكس عبر FileChannel.transferTo / transferFrom
 *   (Zero-Copy DMA بدون استنساخ المصفوفات في ذاكرة JVM).
 */
public class ParallelZeroCopyEngine {

    public static final int CONTROL_PORT = 49332;
    public static final int DATA_STRIPE_PORT = 49333;
    private static final int PROTOCOL_MAGIC = 0x54533358; // "TS3X"
    private static final int SOCKET_BUFFER_BYTES = 4 * 1024 * 1024; // 4 MB
    private static final int DIRECT_IO_BUFFER_BYTES = 512 * 1024; // 512 KB

    public interface TransferTelemetryListener {
        void onSessionStarted(String peerName, boolean isSending, int totalFiles, long totalBytes, int activeStreams);
        void onLiveTelemetry(
                String currentFileName,
                int currentFileIndex,
                int totalFiles,
                long transferredBytes,
                long totalBytes,
                long currentSpeedBps,
                long peakSpeedBps,
                int[] perChannelPercent
        );
        void onFileCompleted(String fileName, long fileSize, long avgSpeedBps, boolean isSending);
        void onSessionCompleted(int completedFiles, long totalBytes, long peakSpeedBps);
        void onSessionError(String errorArabic);
    }

    private final Context appContext;
    private final AtomicBoolean serverRunning = new AtomicBoolean(false);
    private final AtomicBoolean cancelActiveTransfer = new AtomicBoolean(false);

    private ServerSocket controlServerSocket;
    private ServerSocketChannel stripeServerChannel;
    private final ExecutorService acceptorPool = Executors.newCachedThreadPool();

    private final Map<Long, IncomingSessionContext> activeIncomingSessions = new ConcurrentHashMap<>();
    private volatile TransferTelemetryListener telemetryListener;

    public ParallelZeroCopyEngine(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void setTelemetryListener(TransferTelemetryListener listener) {
        this.telemetryListener = listener;
    }

    public void cancelCurrentTransfer() {
        cancelActiveTransfer.set(true);
    }

    // ==================== خادم الاستقبال المتوازي (Receiver Server) ====================

    public synchronized void startReceiverServers() {
        if (serverRunning.getAndSet(true)) {
            return;
        }
        acceptorPool.execute(this::runControlServerLoop);
        acceptorPool.execute(this::runDataStripeServerLoop);
    }

    public synchronized void stopReceiverServers() {
        serverRunning.set(false);
        cancelActiveTransfer.set(true);
        try {
            if (controlServerSocket != null) {
                controlServerSocket.close();
            }
        } catch (Exception ignored) {
        }
        try {
            if (stripeServerChannel != null) {
                stripeServerChannel.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void runControlServerLoop() {
        try {
            controlServerSocket = new ServerSocket();
            controlServerSocket.setReuseAddress(true);
            controlServerSocket.bind(new InetSocketAddress(CONTROL_PORT));

            while (serverRunning.get()) {
                Socket client = controlServerSocket.accept();
                configureHighSpeedSocket(client);
                acceptorPool.execute(() -> handleIncomingControlSession(client));
            }
        } catch (Exception e) {
            if (serverRunning.get()) {
                notifyError("تعذر تشغيل منفذ التحكم للاستقبال: " + e.getMessage());
            }
        }
    }

    private void runDataStripeServerLoop() {
        try {
            stripeServerChannel = ServerSocketChannel.open();
            stripeServerChannel.socket().setReuseAddress(true);
            stripeServerChannel.socket().setReceiveBufferSize(SOCKET_BUFFER_BYTES);
            stripeServerChannel.socket().bind(new InetSocketAddress(DATA_STRIPE_PORT), 32);

            while (serverRunning.get()) {
                SocketChannel dataChannel = stripeServerChannel.accept();
                configureHighSpeedChannel(dataChannel);
                acceptorPool.execute(() -> handleIncomingStripeChannel(dataChannel));
            }
        } catch (Exception e) {
            if (serverRunning.get()) {
                notifyError("تعذر تشغيل قنوات البيانات المتوازية: " + e.getMessage());
            }
        }
    }

    private void handleIncomingControlSession(Socket controlSocket) {
        long sessionId = System.nanoTime();
        try (Socket sock = controlSocket;
             DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()))) {

            int magic = in.readInt();
            if (magic != PROTOCOL_MAGIC) {
                return;
            }

            cancelActiveTransfer.set(false);
            String senderName = in.readUTF();
            int parallelStreams = in.readInt();
            int fileCount = in.readInt();
            long totalBatchBytes = in.readLong();

            List<IncomingFileEntry> entries = new ArrayList<>(fileCount);
            for (int i = 0; i < fileCount; i++) {
                String rawName = sanitizeFileName(in.readUTF());
                String categoryCode = in.readUTF();
                long fileSize = in.readLong();

                ContentCategory cat = ContentCategory.fromFileName(rawName, fileSize);
                for (ContentCategory c : ContentCategory.values()) {
                    if (c.getCode().equalsIgnoreCase(categoryCode)) {
                        cat = c;
                        break;
                    }
                }
                File folder = FileFormatUtils.getReceiveDirectory(appContext, cat.getFolderName());
                File destFile = resolveNonCollidingFile(folder, rawName);

                // حجز المساحة المتصلة مسبقاً على القرص لمنع التجزئة وتسريع الكتابة المتوازية
                try (RandomAccessFile raf = new RandomAccessFile(destFile, "rw")) {
                    if (fileSize > 0) {
                        raf.setLength(fileSize);
                    }
                }

                entries.add(new IncomingFileEntry(i, rawName, cat, fileSize, destFile));
            }

            IncomingSessionContext ctx = new IncomingSessionContext(
                    sessionId,
                    senderName,
                    parallelStreams,
                    totalBatchBytes,
                    entries
            );
            activeIncomingSessions.put(sessionId, ctx);

            notifySessionStarted(senderName, false, fileCount, totalBatchBytes, parallelStreams);

            // إرسال الموافقة ورقم الجلسة للمرسل لبدء ضخ القنوات المتوازية فوراً
            out.writeLong(sessionId);
            out.flush();

            // حلقة قياس السرعة الحية أثناء استقبال الشرائح المتوازية
            long lastSampleTime = System.currentTimeMillis();
            long lastSampleBytes = 0L;
            long peakSpeedBps = 0L;

            while (!cancelActiveTransfer.get()) {
                boolean finished = ctx.allFilesLatch.await(160L, TimeUnit.MILLISECONDS);
                long now = System.currentTimeMillis();
                long currentTotal = ctx.receivedBatchBytes.get();
                long dt = Math.max(1L, now - lastSampleTime);

                if (dt >= 140L || finished) {
                    long currentSpeed = ((currentTotal - lastSampleBytes) * 1000L) / dt;
                    if (currentSpeed > peakSpeedBps) {
                        peakSpeedBps = currentSpeed;
                    }
                    lastSampleTime = now;
                    lastSampleBytes = currentTotal;

                    IncomingFileEntry activeFile = ctx.getCurrentActiveEntry();
                    notifyLiveTelemetry(
                            activeFile != null ? activeFile.fileName : "اكتمال الاستلام",
                            activeFile != null ? (activeFile.index + 1) : fileCount,
                            fileCount,
                            currentTotal,
                            totalBatchBytes,
                            currentSpeed,
                            peakSpeedBps,
                            ctx.snapshotChannelPercents()
                    );
                }

                if (finished) {
                    break;
                }
            }

            // تأكيد الاكتمال للمرسل وحفظ السجل في قاعدة البيانات
            out.writeInt(200);
            out.flush();

            long elapsedMs = Math.max(1L, System.currentTimeMillis() - ctx.startTimeMs);
            long avgSpeed = (totalBatchBytes * 1000L) / elapsedMs;
            if (avgSpeed > peakSpeedBps) {
                peakSpeedBps = avgSpeed;
            }

            TransferDatabaseHelper db = TransferDatabaseHelper.getInstance(appContext);
            for (IncomingFileEntry entry : entries) {
                db.insertRecord(
                        entry.fileName,
                        entry.category.getCode(),
                        entry.fileSize,
                        avgSpeed,
                        TransferRecord.DIR_RECEIVED,
                        senderName,
                        entry.destFile.getAbsolutePath(),
                        TransferRecord.STATUS_COMPLETED
                );
                notifyFileCompleted(entry.fileName, entry.fileSize, avgSpeed, false);
            }

            notifySessionCompleted(entries.size(), totalBatchBytes, peakSpeedBps);
        } catch (Exception e) {
            notifyError("انقطع استقبال الدفعة: " + e.getMessage());
        } finally {
            activeIncomingSessions.remove(sessionId);
        }
    }

    private void handleIncomingStripeChannel(SocketChannel socketChannel) {
        ByteBuffer headerBuf = ByteBuffer.allocate(32);
        ByteBuffer directFallbackBuf = null;
        try (SocketChannel channel = socketChannel) {
            while (serverRunning.get() && !cancelActiveTransfer.get()) {
                headerBuf.clear();
                if (!readFullyOrEof(channel, headerBuf)) {
                    break; // انتهت الشرائح على هذه القناة بنجاح
                }
                headerBuf.flip();
                long sessionId = headerBuf.getLong();
                int channelSlot = headerBuf.getInt();
                int fileIndex = headerBuf.getInt();
                long stripeOffset = headerBuf.getLong();
                long stripeLength = headerBuf.getLong();

                if (sessionId == -1L) {
                    break;
                }

                IncomingSessionContext ctx = activeIncomingSessions.get(sessionId);
                if (ctx == null || fileIndex < 0 || fileIndex >= ctx.entries.size()) {
                    break;
                }

                IncomingFileEntry fileEntry = ctx.entries.get(fileIndex);
                ctx.currentFileIndex = fileIndex;

                if (stripeLength == 0L) {
                    ctx.markFileBytesReceived(fileEntry, 0L);
                    continue;
                }

                try (RandomAccessFile raf = new RandomAccessFile(fileEntry.destFile, "rw");
                     FileChannel fc = raf.getChannel()) {

                    long remaining = stripeLength;
                    long writePos = stripeOffset;

                    while (remaining > 0 && !cancelActiveTransfer.get()) {
                        long step = Math.min(remaining, 1024L * 1024L);
                        long transferred = fc.transferFrom(channel, writePos, step);

                        if (transferred <= 0) {
                            if (directFallbackBuf == null) {
                                directFallbackBuf = ByteBuffer.allocateDirect(DIRECT_IO_BUFFER_BYTES);
                            }
                            directFallbackBuf.clear();
                            int maxRead = (int) Math.min(remaining, DIRECT_IO_BUFFER_BYTES);
                            directFallbackBuf.limit(maxRead);
                            int n = channel.read(directFallbackBuf);
                            if (n < 0) {
                                throw new EOFException("انقطع تدفق الشريحة قبل اكتمالها");
                            }
                            directFallbackBuf.flip();
                            while (directFallbackBuf.hasRemaining()) {
                                writePos += fc.write(directFallbackBuf, writePos);
                            }
                            transferred = n;
                        } else {
                            writePos += transferred;
                        }

                        remaining -= transferred;
                        ctx.recordChannelProgress(channelSlot, stripeLength - remaining, stripeLength);
                        ctx.markFileBytesReceived(fileEntry, transferred);
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ==================== عميل الإرسال المتوازي 3X (Parallel Sender) ====================

    public void sendBatchToPeer(String targetIp, int targetControlPort, List<ShareableItem> items) {
        if (items == null || items.isEmpty()) {
            notifyError("لم يتم اختيار أي ملفات للإرسال");
            return;
        }

        cancelActiveTransfer.set(false);
        int configuredStreams = ThemePreferences.getParallelStreamsCount(appContext);
        long stripeSizeBytes = ThemePreferences.getChunkSizeMb(appContext) * 1024L * 1024L;
        String myDeviceName = ThemePreferences.getDeviceNickname(appContext);

        long totalBytes = 0L;
        for (ShareableItem item : items) {
            totalBytes += Math.max(0L, item.getSizeBytes());
        }

        int effectiveStreams = totalBytes < (3L * 1024L * 1024L)
                ? Math.min(2, configuredStreams)
                : configuredStreams;

        notifySessionStarted(targetIp, true, items.size(), totalBytes, effectiveStreams);

        try (Socket controlSocket = new Socket()) {
            configureHighSpeedSocket(controlSocket);
            controlSocket.connect(new InetSocketAddress(targetIp, targetControlPort), 6000);

            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(controlSocket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(controlSocket.getInputStream()));

            out.writeInt(PROTOCOL_MAGIC);
            out.writeUTF(myDeviceName);
            out.writeInt(effectiveStreams);
            out.writeInt(items.size());
            out.writeLong(totalBytes);

            for (ShareableItem item : items) {
                out.writeUTF(item.getFileName());
                out.writeUTF(item.getCategory().getCode());
                out.writeLong(item.getSizeBytes());
            }
            out.flush();

            long sessionId = in.readLong();

            // بناء طابور الشرائح المتوازية لجميع الملفات المحددة
            ConcurrentLinkedQueue<OutgoingStripeTask> stripeQueue = new ConcurrentLinkedQueue<>();
            for (int fileIdx = 0; fileIdx < items.size(); fileIdx++) {
                ShareableItem item = items.get(fileIdx);
                long size = item.getSizeBytes();
                if (size <= 0L) {
                    stripeQueue.add(new OutgoingStripeTask(fileIdx, item, 0L, 0L));
                    continue;
                }
                // إذا كان المصدر Uri غير قابل للوصول العشوائي كملف مباشر نرسله كشريحة متصلة واحدة على إحدى القنوات
                boolean randomSeekable = canSeekItemDirectly(item);
                if (!randomSeekable || size <= stripeSizeBytes) {
                    stripeQueue.add(new OutgoingStripeTask(fileIdx, item, 0L, size));
                } else {
                    long offset = 0L;
                    while (offset < size) {
                        long len = Math.min(stripeSizeBytes, size - offset);
                        stripeQueue.add(new OutgoingStripeTask(fileIdx, item, offset, len));
                        offset += len;
                    }
                }
            }

            AtomicLong totalSentBytes = new AtomicLong(0L);
            AtomicLongArray channelPercents = new AtomicLongArray(effectiveStreams);
            AtomicBoolean workerFailed = new AtomicBoolean(false);
            CountDownLatch workersDone = new CountDownLatch(effectiveStreams);
            ExecutorService stripeWorkers = Executors.newFixedThreadPool(effectiveStreams);

            final int[] latestFileIdx = new int[]{0};

            for (int slot = 0; slot < effectiveStreams; slot++) {
                final int channelIndex = slot;
                stripeWorkers.execute(() -> {
                    ByteBuffer header = ByteBuffer.allocate(32);
                    ByteBuffer directBuf = ByteBuffer.allocateDirect(DIRECT_IO_BUFFER_BYTES);
                    try (SocketChannel dataChannel = SocketChannel.open()) {
                        configureHighSpeedChannel(dataChannel);
                        dataChannel.connect(new InetSocketAddress(targetIp, DATA_STRIPE_PORT));

                        OutgoingStripeTask task;
                        while (!cancelActiveTransfer.get()
                                && !workerFailed.get()
                                && (task = stripeQueue.poll()) != null) {
                            latestFileIdx[0] = task.fileIndex;
                            header.clear();
                            header.putLong(sessionId);
                            header.putInt(channelIndex);
                            header.putInt(task.fileIndex);
                            header.putLong(task.offset);
                            header.putLong(task.length);
                            header.flip();
                            while (header.hasRemaining()) {
                                dataChannel.write(header);
                            }

                            if (task.length > 0L) {
                                streamOutgoingStripeZeroCopy(
                                        task,
                                        dataChannel,
                                        directBuf,
                                        channelIndex,
                                        channelPercents,
                                        totalSentBytes
                                );
                            }
                        }

                        // إشارة إنهاء نظيفة للقناة
                        header.clear();
                        header.putLong(-1L);
                        header.putInt(channelIndex);
                        header.putInt(0);
                        header.putLong(0L);
                        header.putLong(0L);
                        header.flip();
                        while (header.hasRemaining()) {
                            dataChannel.write(header);
                        }
                    } catch (Exception e) {
                        workerFailed.set(true);
                    } finally {
                        channelPercents.set(channelIndex, 100L);
                        workersDone.countDown();
                    }
                });
            }

            long startTimeMs = System.currentTimeMillis();
            long lastSampleMs = startTimeMs;
            long lastSampleBytes = 0L;
            long peakSpeedBps = 0L;

            while (!cancelActiveTransfer.get()) {
                boolean allDone = workersDone.await(150L, TimeUnit.MILLISECONDS);
                long now = System.currentTimeMillis();
                long sentNow = totalSentBytes.get();
                long dt = Math.max(1L, now - lastSampleMs);

                if (dt >= 130L || allDone) {
                    long speed = ((sentNow - lastSampleBytes) * 1000L) / dt;
                    if (speed > peakSpeedBps) {
                        peakSpeedBps = speed;
                    }
                    lastSampleMs = now;
                    lastSampleBytes = sentNow;

                    int idx = Math.min(items.size() - 1, Math.max(0, latestFileIdx[0]));
                    int[] pctSnapshot = new int[effectiveStreams];
                    for (int i = 0; i < effectiveStreams; i++) {
                        pctSnapshot[i] = (int) channelPercents.get(i);
                    }
                    notifyLiveTelemetry(
                            items.get(idx).getFileName(),
                            idx + 1,
                            items.size(),
                            sentNow,
                            totalBytes,
                            speed,
                            peakSpeedBps,
                            pctSnapshot
                    );
                }
                if (allDone) {
                    break;
                }
            }

            stripeWorkers.shutdownNow();

            if (cancelActiveTransfer.get()) {
                notifyError("تم إيقاف عملية الإرسال بطلب المستخدم");
                return;
            }
            if (workerFailed.get()) {
                notifyError("فشل نقل إحدى الشرائح المتوازية — تحقق من اتصال Wi-Fi بين الجهازين");
                return;
            }

            int ack = in.readInt();
            if (ack == 200) {
                long totalElapsedMs = Math.max(1L, System.currentTimeMillis() - startTimeMs);
                long avgSpeedBps = (totalBytes * 1000L) / totalElapsedMs;
                if (avgSpeedBps > peakSpeedBps) {
                    peakSpeedBps = avgSpeedBps;
                }

                TransferDatabaseHelper db = TransferDatabaseHelper.getInstance(appContext);
                for (ShareableItem item : items) {
                    db.insertRecord(
                            item.getFileName(),
                            item.getCategory().getCode(),
                            item.getSizeBytes(),
                            avgSpeedBps,
                            TransferRecord.DIR_SENT,
                            targetIp,
                            item.getFilePath() != null ? item.getFilePath() : "",
                            TransferRecord.STATUS_COMPLETED
                    );
                    notifyFileCompleted(item.getFileName(), item.getSizeBytes(), avgSpeedBps, true);
                }
                notifySessionCompleted(items.size(), totalBytes, peakSpeedBps);
            }
        } catch (Exception e) {
            notifyError("تعذر الاتصال بالجهاز المستلم (" + targetIp + "): " + e.getMessage());
        }
    }

    private void streamOutgoingStripeZeroCopy(
            OutgoingStripeTask task,
            SocketChannel dataChannel,
            ByteBuffer directBuf,
            int channelIndex,
            AtomicLongArray channelPercents,
            AtomicLong totalSentBytes
    ) throws Exception {
        ShareableItem item = task.item;
        if (item.getFilePath() != null && new File(item.getFilePath()).canRead()) {
            try (FileInputStream fis = new FileInputStream(item.getFilePath());
                 FileChannel fc = fis.getChannel()) {
                sendFromFileChannelZeroCopy(
                        fc,
                        task.offset,
                        task.length,
                        dataChannel,
                        directBuf,
                        channelIndex,
                        channelPercents,
                        totalSentBytes
                );
                return;
            }
        }

        if (item.getContentUri() != null) {
            try (ParcelFileDescriptor pfd =
                         appContext.getContentResolver().openFileDescriptor(item.getContentUri(), "r")) {
                if (pfd != null && pfd.getStatSize() > 0) {
                    try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                         FileChannel fc = fis.getChannel()) {
                        sendFromFileChannelZeroCopy(
                                fc,
                                task.offset,
                                task.length,
                                dataChannel,
                                directBuf,
                                channelIndex,
                                channelPercents,
                                totalSentBytes
                        );
                        return;
                    }
                }
            } catch (Exception ignored) {
            }

            // مسار احتياطي مباشر عبر DirectByteBuffer لأي مزود محتوى افتراضي
            try (InputStream is = appContext.getContentResolver().openInputStream(item.getContentUri())) {
                if (is == null) {
                    throw new EOFException("تعذر فتح الملف للقراءة");
                }
                byte[] heapChunk = new byte[128 * 1024];
                long remaining = task.length;
                while (remaining > 0 && !cancelActiveTransfer.get()) {
                    int read = is.read(heapChunk, 0, (int) Math.min(heapChunk.length, remaining));
                    if (read < 0) {
                        break;
                    }
                    directBuf.clear();
                    directBuf.put(heapChunk, 0, read);
                    directBuf.flip();
                    while (directBuf.hasRemaining()) {
                        dataChannel.write(directBuf);
                    }
                    remaining -= read;
                    totalSentBytes.addAndGet(read);
                    long pct = ((task.length - remaining) * 100L) / Math.max(1L, task.length);
                    channelPercents.set(channelIndex, pct);
                }
            }
        }
    }

    private void sendFromFileChannelZeroCopy(
            FileChannel fc,
            long startOffset,
            long totalLength,
            SocketChannel dataChannel,
            ByteBuffer directBuf,
            int channelIndex,
            AtomicLongArray channelPercents,
            AtomicLong totalSentBytes
    ) throws Exception {
        long pos = startOffset;
        long remaining = totalLength;

        while (remaining > 0 && !cancelActiveTransfer.get()) {
            long step = Math.min(remaining, 1024L * 1024L);
            long sent = fc.transferTo(pos, step, dataChannel);
            if (sent <= 0) {
                directBuf.clear();
                directBuf.limit((int) Math.min(remaining, DIRECT_IO_BUFFER_BYTES));
                int read = fc.read(directBuf, pos);
                if (read < 0) {
                    throw new EOFException("نهاية غير متوقعة للملف المصدر");
                }
                directBuf.flip();
                while (directBuf.hasRemaining()) {
                    dataChannel.write(directBuf);
                }
                sent = read;
            }
            pos += sent;
            remaining -= sent;
            totalSentBytes.addAndGet(sent);
            long pct = ((totalLength - remaining) * 100L) / Math.max(1L, totalLength);
            channelPercents.set(channelIndex, pct);
        }
    }

    private boolean canSeekItemDirectly(ShareableItem item) {
        if (item.getFilePath() != null && new File(item.getFilePath()).canRead()) {
            return true;
        }
        if (item.getContentUri() != null) {
            try (ParcelFileDescriptor pfd =
                         appContext.getContentResolver().openFileDescriptor(item.getContentUri(), "r")) {
                return pfd != null && pfd.getStatSize() > 0;
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    private static boolean readFullyOrEof(SocketChannel channel, ByteBuffer buffer) throws Exception {
        int totalRead = 0;
        while (buffer.hasRemaining()) {
            int n = channel.read(buffer);
            if (n < 0) {
                if (totalRead == 0) {
                    return false;
                }
                throw new EOFException("انقطع الاتصال أثناء قراءة ترويسة الشريحة");
            }
            totalRead += n;
        }
        return true;
    }

    private static void configureHighSpeedSocket(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(SOCKET_BUFFER_BYTES);
            socket.setReceiveBufferSize(SOCKET_BUFFER_BYTES);
            socket.setTrafficClass(0x08); // IPTOS_THROUGHPUT
            socket.setKeepAlive(true);
        } catch (Exception ignored) {
        }
    }

    private static void configureHighSpeedChannel(SocketChannel channel) {
        try {
            channel.configureBlocking(true);
            configureHighSpeedSocket(channel.socket());
        } catch (Exception ignored) {
        }
    }

    private static String sanitizeFileName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "file_" + System.currentTimeMillis();
        }
        return raw.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    private static File resolveNonCollidingFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int counter = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + counter + ext);
            counter++;
        }
        return candidate;
    }

    // ==================== إشعارات المستمع ====================

    private void notifySessionStarted(String peer, boolean sending, int files, long bytes, int streams) {
        TransferTelemetryListener l = telemetryListener;
        if (l != null) {
            l.onSessionStarted(peer, sending, files, bytes, streams);
        }
    }

    private void notifyLiveTelemetry(
            String fileName,
            int fileIdx,
            int totalFiles,
            long doneBytes,
            long totalBytes,
            long speedBps,
            long peakBps,
            int[] channelPct
    ) {
        TransferTelemetryListener l = telemetryListener;
        if (l != null) {
            l.onLiveTelemetry(fileName, fileIdx, totalFiles, doneBytes, totalBytes, speedBps, peakBps, channelPct);
        }
    }

    private void notifyFileCompleted(String fileName, long size, long speed, boolean sending) {
        TransferTelemetryListener l = telemetryListener;
        if (l != null) {
            l.onFileCompleted(fileName, size, speed, sending);
        }
    }

    private void notifySessionCompleted(int files, long bytes, long peakBps) {
        TransferTelemetryListener l = telemetryListener;
        if (l != null) {
            l.onSessionCompleted(files, bytes, peakBps);
        }
    }

    private void notifyError(String msg) {
        TransferTelemetryListener l = telemetryListener;
        if (l != null) {
            l.onSessionError(msg);
        }
    }

    // ==================== هياكل الجلسات الداخلية ====================

    private static final class OutgoingStripeTask {
        final int fileIndex;
        final ShareableItem item;
        final long offset;
        final long length;

        OutgoingStripeTask(int fileIndex, ShareableItem item, long offset, long length) {
            this.fileIndex = fileIndex;
            this.item = item;
            this.offset = offset;
            this.length = length;
        }
    }

    private static final class IncomingFileEntry {
        final int index;
        final String fileName;
        final ContentCategory category;
        final long fileSize;
        final File destFile;
        final AtomicLong receivedFileBytes = new AtomicLong(0L);
        final AtomicBoolean markedDone = new AtomicBoolean(false);

        IncomingFileEntry(int index, String fileName, ContentCategory category, long fileSize, File destFile) {
            this.index = index;
            this.fileName = fileName;
            this.category = category;
            this.fileSize = fileSize;
            this.destFile = destFile;
        }
    }

    private static final class IncomingSessionContext {
        final long sessionId;
        final String senderName;
        final int parallelStreams;
        final long totalBatchBytes;
        final List<IncomingFileEntry> entries;
        final CountDownLatch allFilesLatch;
        final AtomicLong receivedBatchBytes = new AtomicLong(0L);
        final AtomicLongArray channelPercents;
        final long startTimeMs = System.currentTimeMillis();
        volatile int currentFileIndex = 0;

        IncomingSessionContext(
                long sessionId,
                String senderName,
                int parallelStreams,
                long totalBatchBytes,
                List<IncomingFileEntry> entries
        ) {
            this.sessionId = sessionId;
            this.senderName = senderName;
            this.parallelStreams = Math.max(1, parallelStreams);
            this.totalBatchBytes = totalBatchBytes;
            this.entries = entries;
            this.allFilesLatch = new CountDownLatch(entries.size());
            this.channelPercents = new AtomicLongArray(this.parallelStreams);
        }

        void recordChannelProgress(int slot, long done, long total) {
            if (slot >= 0 && slot < channelPercents.length()) {
                long pct = (done * 100L) / Math.max(1L, total);
                channelPercents.set(slot, pct);
            }
        }

        void markFileBytesReceived(IncomingFileEntry entry, long delta) {
            if (delta > 0) {
                receivedBatchBytes.addAndGet(delta);
            }
            long after = entry.receivedFileBytes.addAndGet(delta);
            if (after >= entry.fileSize && entry.markedDone.compareAndSet(false, true)) {
                allFilesLatch.countDown();
            }
        }

        IncomingFileEntry getCurrentActiveEntry() {
            int idx = Math.max(0, Math.min(entries.size() - 1, currentFileIndex));
            return entries.isEmpty() ? null : entries.get(idx);
        }

        int[] snapshotChannelPercents() {
            int[] arr = new int[channelPercents.length()];
            for (int i = 0; i < arr.length; i++) {
                arr[i] = (int) channelPercents.get(i);
            }
            return arr;
        }
    }
}
