package com.takegai.fastcode.code;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 本地备份 / 恢复。
 *
 * <p>只做两件事：把当前取件码 + 预设取件点序列化成一份带校验和的 JSON；
 * 恢复时先预览、再按「合并 / 覆盖」写回本地。所有文件都由用户自己选位置，
 * 不联网、不上传；加密备份的密码只在本机参与 PBKDF2 派生，不落盘。</p>
 *
 * <p>格式（明文 JSON）：</p>
 * <pre>
 * {
 *   "app": "takegai-fastcode",
 *   "format": 1,
 *   "createdAt": 1730000000000,
 *   "codes": [ { code, time, taken, source, courier, place, tracking, address, addrLabel, goods } ],
 *   "addresses": [ { id, label, address } ],
 *   "sha256": "..."   // codes + addresses 规范化 JSON 的 SHA-256
 * }
 * </pre>
 *
 * <p>加密文件是同一个 JSON 的 AES/GCM 密文，外层带 magic / 迭代次数 / salt / iv，
 * 密码错误时 GCM 校验失败，直接拒绝恢复，不会写入半截数据。</p>
 */
public final class BackupManager {

    public static final String MIME_JSON = "application/json";
    public static final String EXT_JSON = ".json";
    public static final String EXT_ENCRYPTED = ".tkbk";

    private static final byte[] MAGIC = { 'T', 'K', 'B', 'K', '1' };
    private static final int VERSION = 1;
    private static final int ITERATIONS = 120000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int MAX_SNAPSHOTS = 3;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private BackupManager() {
    }

    /** 备份 / 恢复失败的原因，UI 拿它决定提示哪句文案 */
    public static final class BackupException extends Exception {
        public BackupException(String message) {
            super(message);
        }

        public BackupException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 解析完成的一份备份（还没写回本地） */
    public static final class Preview {
        public final long createdAt;
        public final boolean encrypted;
        public final boolean checksumValid;
        public final List<PickupCode> codes;
        public final List<AddressBook.Preset> addresses;
        /** 本地已经有同码值 / 同地址的条数：合并恢复时以本地为准 */
        public final int conflictCodes;
        public final int conflictAddresses;

        Preview(long createdAt, boolean encrypted, boolean checksumValid,
                List<PickupCode> codes, List<AddressBook.Preset> addresses,
                int conflictCodes, int conflictAddresses) {
            this.createdAt = createdAt;
            this.encrypted = encrypted;
            this.checksumValid = checksumValid;
            this.codes = codes;
            this.addresses = addresses;
            this.conflictCodes = conflictCodes;
            this.conflictAddresses = conflictAddresses;
        }

        public int pendingCount() {
            int n = 0;
            for (PickupCode item : codes) {
                if (!item.taken) {
                    n++;
                }
            }
            return n;
        }
    }

    // ────────────────────────────── 导出 ──────────────────────────────

    /** 当前数据的完整 JSON 文本（含校验和），可直接写文件 */
    public static String exportJson(Context context) {
        List<PickupCode> codes = CodeStore.all(context);
        List<AddressBook.Preset> addresses = AddressBook.all(context);
        try {
            JSONObject root = new JSONObject();
            root.put("app", "takegai-fastcode");
            root.put("format", VERSION);
            root.put("createdAt", System.currentTimeMillis());
            root.put("codes", codesArray(codes));
            root.put("addresses", addressesArray(addresses));
            root.put("sha256", sha256(payloadString(codes, addresses)));
            return root.toString(2);
        } catch (Exception e) {
            // 本机数据序列化不会因为外部输入失败，真失败就返回一个空备份而不是崩
            android.util.Log.w("FastCode", "export backup failed", e);
            return "{\"app\":\"takegai-fastcode\",\"format\":1,\"codes\":[],\"addresses\":[]}";
        }
    }

    /** 这份文件是不是加密备份（UI 据此决定先弹密码框还是直接预览） */
    public static boolean isEncrypted(byte[] raw) {
        return raw != null && startsWith(raw, MAGIC);
    }

    /** 建议的文件名前缀（不含时间戳，系统文件选择器会自己处理重名） */
    public static String suggestedName(Context context, boolean encrypted, long time) {
        java.text.SimpleDateFormat format =
                new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault());
        String stamp = format.format(new java.util.Date(time));
        return "takegai-" + stamp + (encrypted ? EXT_ENCRYPTED : EXT_JSON);
    }

    /** 把 JSON 加密成可落盘的字节；密码为空时抛异常 */
    public static byte[] encrypt(String json, char[] password) throws BackupException {
        if (password == null || password.length < 6) {
            throw new BackupException("password_short");
        }
        byte[] salt = randomBytes(SALT_BYTES);
        byte[] iv = randomBytes(IV_BYTES);
        try {
            SecretKey key = derive(password, salt);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] cipherText = cipher.doFinal(json.getBytes(UTF8));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.write(MAGIC);
            out.writeByte(VERSION);
            out.writeInt(ITERATIONS);
            out.writeInt(salt.length);
            out.write(salt);
            out.writeInt(iv.length);
            out.write(iv);
            out.write(cipherText);
            out.flush();
            return bytes.toByteArray();
        } catch (GeneralSecurityException e) {
            throw new BackupException("encrypt_failed", e);
        } catch (Exception e) {
            throw new BackupException("encrypt_failed", e);
        }
    }

    // ────────────────────────────── 解析 / 预览 ──────────────────────────────

    /**
     * 解析一份备份文件（可自动识别明文 JSON / 加密文件）。
     *
     * @param password 加密文件必填；明文可传 null
     */
    public static Preview parse(Context context, byte[] raw, char[] password) throws BackupException {
        if (raw == null || raw.length == 0) {
            throw new BackupException("empty");
        }
        boolean encrypted = startsWith(raw, MAGIC);
        String json;
        if (encrypted) {
            if (password == null || password.length == 0) {
                throw new BackupException("password_required");
            }
            json = decrypt(raw, password);
        } else {
            json = new String(raw, UTF8);
        }

        long createdAt;
        List<PickupCode> codes;
        List<AddressBook.Preset> addresses;
        String stored;
        try {
            JSONObject root = new JSONObject(json);
            createdAt = root.optLong("createdAt", 0L);
            codes = parseCodes(root.optJSONArray("codes"));
            addresses = parseAddresses(root.optJSONArray("addresses"));
            stored = root.optString("sha256", "");
        } catch (Exception e) {
            android.util.Log.w("FastCode", "backup json parse failed", e);
            throw new BackupException("bad_format", e);
        }

        boolean checksumValid = stored.length() > 0
                && stored.equalsIgnoreCase(sha256(payloadString(codes, addresses)));

        int conflictCodes = 0;
        Set<String> localCodes = new HashSet<String>();
        if (context != null) {
            for (PickupCode item : CodeStore.all(context)) {
                localCodes.add(item.code.toLowerCase(Locale.ROOT));
            }
        }
        for (PickupCode item : codes) {
            if (localCodes.contains(item.code.toLowerCase(Locale.ROOT))) {
                conflictCodes++;
            }
        }

        int conflictAddresses = 0;
        Set<String> localAddresses = new HashSet<String>();
        if (context != null) {
            for (AddressBook.Preset p : AddressBook.all(context)) {
                localAddresses.add(AddressBook.normalize(p.address));
            }
        }
        for (AddressBook.Preset p : addresses) {
            if (localAddresses.contains(AddressBook.normalize(p.address))) {
                conflictAddresses++;
            }
        }

        return new Preview(createdAt, encrypted, checksumValid, codes, addresses,
                conflictCodes, conflictAddresses);
    }

    private static String decrypt(byte[] raw, char[] password) throws BackupException {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new BackupException("bad_version");
            }
            int iterations = in.readInt();
            int saltLen = in.readInt();
            if (saltLen <= 0 || saltLen > 64) {
                throw new BackupException("bad_format");
            }
            byte[] salt = new byte[saltLen];
            in.readFully(salt);
            int ivLen = in.readInt();
            if (ivLen <= 0 || ivLen > 32) {
                throw new BackupException("bad_format");
            }
            byte[] iv = new byte[ivLen];
            in.readFully(iv);
            byte[] cipherText = new byte[in.available()];
            in.readFully(cipherText);

            SecretKey key = derive(password, salt, iterations);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(cipherText);
            return new String(plain, UTF8);
        } catch (BackupException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            // GCM tag 校验失败：密码不对或文件被改过
            throw new BackupException("bad_password", e);
        } catch (Exception e) {
            throw new BackupException("bad_format", e);
        }
    }

    // ────────────────────────────── 恢复 ──────────────────────────────

    /**
     * 把预览里的数据写回本地。
     *
     * @param overwrite true = 完全用备份替换；false = 合并，本地已有记录不变，
     *                  只补空字段、追加备份里独有的条数
     * @return true 表示写盘成功
     */
    public static boolean restore(Context context, Preview preview, boolean overwrite)
            throws BackupException {
        if (preview == null) {
            throw new BackupException("empty");
        }
        if (!preview.checksumValid) {
            throw new BackupException("checksum");
        }
        // 恢复前先留一份快照，走错了还能退回来；快照失败不拦恢复
        try {
            snapshot(context);
        } catch (Exception ignored) {
        }

        if (overwrite) {
            if (!CodeStore.replaceAll(context, preview.codes)) {
                throw new BackupException("write_failed");
            }
            if (!AddressBook.replaceAll(context, preview.addresses)) {
                throw new BackupException("write_failed");
            }
            return true;
        }

        // 合并：码值相同视为同一条，本地状态（时间 / 已取）优先，只补空的元信息
        List<PickupCode> localCodes = CodeStore.all(context);
        Set<String> seen = new HashSet<String>();
        for (PickupCode item : localCodes) {
            seen.add(item.code.toLowerCase(Locale.ROOT));
        }
        for (PickupCode from : preview.codes) {
            String key = from.code.toLowerCase(Locale.ROOT);
            if (seen.contains(key)) {
                for (PickupCode local : localCodes) {
                    if (local.code.toLowerCase(Locale.ROOT).equals(key)) {
                        fillEmpty(local, from);
                        break;
                    }
                }
            } else {
                localCodes.add(from);
                seen.add(key);
            }
        }
        if (!CodeStore.replaceAll(context, localCodes)) {
            throw new BackupException("write_failed");
        }

        List<AddressBook.Preset> localAddresses = AddressBook.all(context);
        Set<String> addresses = new HashSet<String>();
        for (AddressBook.Preset p : localAddresses) {
            addresses.add(AddressBook.normalize(p.address));
        }
        for (AddressBook.Preset from : preview.addresses) {
            if (addresses.add(AddressBook.normalize(from.address))) {
                localAddresses.add(from);
            }
        }
        if (!AddressBook.replaceAll(context, localAddresses)) {
            throw new BackupException("write_failed");
        }
        return true;
    }

    /** 只补空字段，不覆盖本地已有的值 */
    private static void fillEmpty(PickupCode target, PickupCode from) {
        if (target.courier.length() == 0 && from.courier.length() > 0) {
            target.courier = from.courier;
        }
        if (target.place.length() == 0 && from.place.length() > 0) {
            target.place = from.place;
        }
        if (target.tracking.length() == 0 && from.tracking.length() > 0) {
            target.tracking = from.tracking;
        }
        if (target.address.length() == 0 && from.address.length() > 0) {
            target.address = from.address;
        }
        if (target.addrLabel.length() == 0 && from.addrLabel.length() > 0) {
            target.addrLabel = from.addrLabel;
        }
        if (target.goods.length() == 0 && from.goods.length() > 0) {
            target.goods = from.goods;
        }
    }

    // ────────────────────────────── 自动快照 ──────────────────────────────

    /** 恢复前自动留一份明文快照（只在应用私有目录，最多留 3 份） */
    public static File snapshot(Context context) throws BackupException {
        File dir = new File(context.getFilesDir(), "backups");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new BackupException("write_failed");
        }
        File target = new File(dir, "auto-" + System.currentTimeMillis() + EXT_JSON);
        File temp = new File(target.getPath() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(temp);
            out.write(exportJson(context).getBytes(UTF8));
            out.getFD().sync();
            out.close();
            out = null;
            if (!CodeStore.renameOver(temp, target)) {
                throw new BackupException("write_failed");
            }
        } catch (BackupException e) {
            throw e;
        } catch (Exception e) {
            throw new BackupException("write_failed", e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
            if (temp.exists()) {
                temp.delete();
            }
        }
        pruneSnapshots(dir);
        return target;
    }

    /** 最近一份自动快照；没有返回 null */
    public static Preview latestSnapshot(Context context) {
        File dir = new File(context.getFilesDir(), "backups");
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            return null;
        }
        File latest = null;
        for (File f : files) {
            if (!f.getName().startsWith("auto-") || !f.getName().endsWith(EXT_JSON)) {
                continue;
            }
            if (latest == null || f.getName().compareTo(latest.getName()) > 0) {
                latest = f;
            }
        }
        if (latest == null) {
            return null;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(latest);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bytes.write(buf, 0, n);
            }
            return parse(context, bytes.toByteArray(), null);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void pruneSnapshots(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        List<File> snapshots = new ArrayList<File>();
        for (File f : files) {
            if (f.getName().startsWith("auto-") && f.getName().endsWith(EXT_JSON)) {
                snapshots.add(f);
            }
        }
        if (snapshots.size() <= MAX_SNAPSHOTS) {
            return;
        }
        java.util.Collections.sort(snapshots, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (int i = 0; i < snapshots.size() - MAX_SNAPSHOTS; i++) {
            snapshots.get(i).delete();
        }
    }

    // ────────────────────────────── 序列化工具 ──────────────────────────────

    private static JSONArray codesArray(List<PickupCode> codes) {
        JSONArray array = new JSONArray();
        for (PickupCode item : codes) {
            JSONObject o = new JSONObject();
            try {
                o.put("code", item.code);
                o.put("time", item.time);
                o.put("taken", item.taken);
                o.put("source", item.source);
                o.put("courier", item.courier);
                o.put("place", item.place);
                o.put("tracking", item.tracking);
                o.put("address", item.address);
                o.put("addrLabel", item.addrLabel);
                o.put("goods", item.goods);
            } catch (Exception ignored) {
                continue;
            }
            array.put(o);
        }
        return array;
    }

    private static JSONArray addressesArray(List<AddressBook.Preset> addresses) {
        JSONArray array = new JSONArray();
        for (AddressBook.Preset p : addresses) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", p.id);
                o.put("label", p.label);
                o.put("address", p.address);
            } catch (Exception ignored) {
                continue;
            }
            array.put(o);
        }
        return array;
    }

    private static List<PickupCode> parseCodes(JSONArray array) {
        List<PickupCode> list = new ArrayList<PickupCode>();
        if (array == null) {
            return list;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String code = o.optString("code", "").trim();
            if (code.length() == 0) {
                continue;
            }
            list.add(new PickupCode(code, o.optLong("time", 0L),
                    o.optBoolean("taken", false), o.optString("source", ""),
                    o.optString("courier", ""), o.optString("place", ""),
                    o.optString("tracking", ""), o.optString("address", ""),
                    o.optString("addrLabel", ""), o.optString("goods", "")));
        }
        return list;
    }

    private static List<AddressBook.Preset> parseAddresses(JSONArray array) {
        List<AddressBook.Preset> list = new ArrayList<AddressBook.Preset>();
        if (array == null) {
            return list;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String address = o.optString("address", "").trim();
            if (address.length() < 4) {
                continue;
            }
            String label = o.optString("label", "").trim();
            String id = o.optString("id", "").trim();
            list.add(new AddressBook.Preset(id.length() == 0 ? "p" + i : id,
                    label.length() == 0 ? "地址" : label, address));
        }
        return list;
    }

    /** 校验和用的规范字符串：只含 codes + addresses，字段顺序固定 */
    private static String payloadString(List<PickupCode> codes, List<AddressBook.Preset> addresses) {
        try {
            JSONObject o = new JSONObject();
            o.put("codes", codesArray(codes));
            o.put("addresses", addressesArray(addresses));
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(UTF8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static SecretKey derive(char[] password, byte[] salt) throws GeneralSecurityException {
        return derive(password, salt, ITERATIONS);
    }

    private static SecretKey derive(char[] password, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            // PBKDF2WithHmacSHA256 要 API 26；minSdk 23 上统一用 SHA1 变体，
            // 12 万次迭代对「本地备份密码」这个强度足够了。
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
            return new SecretKeySpec(factory.generateSecret(spec).getEncoded(), "AES");
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
