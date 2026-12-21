package com.czhcc.agentgraph.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
final class ModelSecrets {
    private final SecureRandom random = new SecureRandom();
    private final Path keyFile;
    private SecretKey key;

    ModelSecrets(@Value("${agent.model-master-key}") String encoded,
                 @Value("${agent.model-key-file}") String path) {
        keyFile = Path.of(path).toAbsolutePath();
        if (!encoded.isBlank()) key = decode(encoded);
    }

    private static SecretKey decode(String encoded) {
        var bytes = Base64.getDecoder().decode(encoded.strip());
        if (bytes.length != 32) throw new IllegalArgumentException("模型主密钥必须为 Base64 编码的 32 字节");
        return new SecretKeySpec(bytes, "AES");
    }

    // Create only on the first write. Never replace a lost key when reading existing profiles.
    private synchronized SecretKey key(boolean create) throws IOException {
        if (key != null) return key;
        if (create && Files.notExists(keyFile)) {
            Files.createDirectories(keyFile.getParent());
            if (keyFile.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(keyFile, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(keyFile);
            }
            Files.writeString(keyFile, Base64.getEncoder().encodeToString(random.generateSeed(32)));
        }
        key = decode(Files.readString(keyFile));
        return key;
    }

    private Cipher cipher(int mode, String binding, byte[] iv) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key(mode == Cipher.ENCRYPT_MODE), new GCMParameterSpec(128, iv));
        cipher.updateAAD(binding.getBytes(UTF_8));
        return cipher;
    }

    String encrypt(ModelProfile profile, String secret) {
        return encrypt(profile.id + "@" + profile.baseUrl, secret);
    }

    String encrypt(String binding, String secret) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            byte[] bytes = cipher(Cipher.ENCRYPT_MODE, binding, iv).doFinal(secret.getBytes(UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + bytes.length).put(iv).put(bytes).array());
        } catch (GeneralSecurityException | IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("无法保存密钥，请检查模型主密钥及文件权限");
        }
    }

    String decrypt(ModelProfile profile) {
        return decrypt(profile.id + "@" + profile.baseUrl, profile.encryptedKey);
    }

    String decrypt(String binding, String encrypted) {
        try {
            var bytes = Base64.getDecoder().decode(encrypted);
            if (bytes.length < 28) throw new IllegalArgumentException();
            var iv = new byte[12];
            ByteBuffer.wrap(bytes).get(iv);
            return new String(cipher(Cipher.DECRYPT_MODE, binding, iv).doFinal(bytes, 12, bytes.length - 12), UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("无法读取凭证，请恢复主密钥或重新填写凭证");
        }
    }
}
