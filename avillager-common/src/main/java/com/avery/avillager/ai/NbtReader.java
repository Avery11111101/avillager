package com.avery.avillager.ai;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 輕量純 Java NBT 二進位讀取器（Big-Endian，無外部依賴）。
 * 專供解析 Minecraft 結構/藍圖檔案（如 {@code .litematic}）。
 */
public final class NbtReader {

    public static final int TAG_END = 0;
    public static final int TAG_BYTE = 1;
    public static final int TAG_SHORT = 2;
    public static final int TAG_INT = 3;
    public static final int TAG_LONG = 4;
    public static final int TAG_FLOAT = 5;
    public static final int TAG_DOUBLE = 6;
    public static final int TAG_BYTE_ARRAY = 7;
    public static final int TAG_STRING = 8;
    public static final int TAG_LIST = 9;
    public static final int TAG_COMPOUND = 10;
    public static final int TAG_INT_ARRAY = 11;
    public static final int TAG_LONG_ARRAY = 12;

    public static final long MAX_DECOMPRESSED_BYTES = 32L * 1024L * 1024L;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_COLLECTION_SIZE = 1_000_000;
    private static final int MAX_TOTAL_ELEMENTS = 2_000_000;

    private NbtReader() {
    }

    /**
     * 從可能經過 GZIP 壓縮的 NBT 位元組讀取根節點 Compound。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> readRootCompound(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("NBT 資料為空。");
        }
        try (InputStream raw = new ByteArrayInputStream(data);
             InputStream decoded = isGzip(data) ? new GZIPInputStream(raw) : raw;
             // 在 GZIPInputStream 外層包入位元組上限串流，防止解壓炸彈耗盡記憶體
             InputStream limited = new LimitedInputStream(decoded, MAX_DECOMPRESSED_BYTES);
             DataInputStream in = new DataInputStream(new BufferedInputStream(limited))) {
            int rootType = in.readUnsignedByte();
            if (rootType != TAG_COMPOUND) {
                throw new IOException("NBT 根節點必須為 Compound（目前類型：" + rootType + "）。");
            }
            // 根節點名稱（通常為空字串）
            in.readUTF();
            ReadBudget budget = new ReadBudget(MAX_TOTAL_ELEMENTS);
            return (Map<String, Object>) readPayload(in, TAG_COMPOUND, 0, budget);
        }
    }

    public static boolean isGzip(byte[] data) {
        return data != null && data.length >= 2
                && (data[0] & 0xFF) == 0x1F
                && (data[1] & 0xFF) == 0x8B;
    }

    private static Object readPayload(DataInputStream in, int tagType, int depth, ReadBudget budget) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("NBT 巢狀層級超過上限（" + MAX_DEPTH + "）。");
        }
        budget.consume(1);
        return switch (tagType) {
            case TAG_END -> null;
            case TAG_BYTE -> in.readByte();
            case TAG_SHORT -> in.readShort();
            case TAG_INT -> in.readInt();
            case TAG_LONG -> in.readLong();
            case TAG_FLOAT -> in.readFloat();
            case TAG_DOUBLE -> in.readDouble();
            case TAG_BYTE_ARRAY -> readByteArray(in, budget);
            case TAG_STRING -> in.readUTF();
            case TAG_LIST -> readList(in, depth + 1, budget);
            case TAG_COMPOUND -> readCompound(in, depth + 1, budget);
            case TAG_INT_ARRAY -> readIntArray(in, budget);
            case TAG_LONG_ARRAY -> readLongArray(in, budget);
            default -> throw new IOException("未知的 NBT 標籤類型：" + tagType);
        };
    }

    private static byte[] readByteArray(DataInputStream in, ReadBudget budget) throws IOException {
        int len = checkSize(in.readInt(), "ByteArray");
        budget.consume(len);
        byte[] arr = new byte[len];
        in.readFully(arr);
        return arr;
    }

    private static int[] readIntArray(DataInputStream in, ReadBudget budget) throws IOException {
        int len = checkSize(in.readInt(), "IntArray");
        budget.consume(len);
        int[] arr = new int[len];
        for (int i = 0; i < len; i++) {
            arr[i] = in.readInt();
        }
        return arr;
    }

    private static long[] readLongArray(DataInputStream in, ReadBudget budget) throws IOException {
        int len = checkSize(in.readInt(), "LongArray");
        budget.consume(len);
        long[] arr = new long[len];
        for (int i = 0; i < len; i++) {
            arr[i] = in.readLong();
        }
        return arr;
    }

    private static List<Object> readList(DataInputStream in, int depth, ReadBudget budget) throws IOException {
        int elemType = in.readUnsignedByte();
        int len = checkSize(in.readInt(), "List");
        if (elemType == TAG_END && len > 0) {
            throw new IOException("NBT List 元素類型不可為 TAG_END（長度：" + len + "）。");
        }
        budget.ensureRemaining(len);
        List<Object> list = new ArrayList<>(Math.min(len, 1024));
        for (int i = 0; i < len; i++) {
            list.add(readPayload(in, elemType, depth, budget));
        }
        return list;
    }

    private static Map<String, Object> readCompound(DataInputStream in, int depth, ReadBudget budget) throws IOException {
        Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            int type = in.readUnsignedByte();
            if (type == TAG_END) {
                break;
            }
            String name = in.readUTF();
            map.put(name, readPayload(in, type, depth, budget));
        }
        return map;
    }

    private static int checkSize(int len, String label) throws IOException {
        if (len < 0 || len > MAX_COLLECTION_SIZE) {
            throw new IOException("NBT " + label + " 長度異常：" + len);
        }
        return len;
    }

    /**
     * 追蹤單次 NBT 解析的總節點與元素配額，防止巢狀結構或大量陣列耗盡資源。
     */
    private static final class ReadBudget {
        private int remaining;

        ReadBudget(int maxTotalElements) {
            this.remaining = maxTotalElements;
        }

        void ensureRemaining(int needed) throws IOException {
            if (needed < 0 || needed > remaining) {
                throw new IOException("NBT 總元素數量超過上限（" + MAX_TOTAL_ELEMENTS + "）。");
            }
        }

        void consume(int count) throws IOException {
            ensureRemaining(count);
            remaining -= count;
        }
    }

    /**
     * 限制解壓後可讀取的最大位元組數，防範 GZIP 解壓炸彈。
     */
    private static final class LimitedInputStream extends FilterInputStream {
        private final long maxBytes;
        private long bytesRead;

        LimitedInputStream(InputStream in, long maxBytes) {
            super(in);
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                advance(1L);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                advance(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            if (skipped > 0) {
                advance(skipped);
            }
            return skipped;
        }

        private void advance(long count) throws IOException {
            bytesRead += count;
            if (bytesRead > maxBytes) {
                throw new IOException("NBT 解壓後資料大小超過上限（" + maxBytes + " bytes）。");
            }
        }
    }
}
