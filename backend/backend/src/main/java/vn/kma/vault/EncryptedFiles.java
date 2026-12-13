package vn.kma.vault;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
class EncryptedFiles {
    static final long MAX_BYTES = 10L * 1024 * 1024;
    private final Path root;
    private final byte[] masterKey;
    private final String keyId;

    EncryptedFiles(@Value("${vault.storage}") Path root, @Value("${vault.master-key}") String master,
                   @Value("${vault.master-key-id}") String keyId) {
        if (!keyId.matches("[a-zA-Z0-9_-]{1,80}")) throw new IllegalStateException("Invalid key ID");
        this.root = root.toAbsolutePath().normalize();
        this.masterKey = SecretTokens.key(master);
        this.keyId = keyId;
    }

    Envelope write(UUID id, byte[] plain) throws GeneralSecurityException, IOException {
        byte[] dataKey = SecretTokens.randomBytes(32);
        byte[] keyNonce = SecretTokens.randomBytes(12);
        byte[] contentNonce = SecretTokens.randomBytes(12);
        byte[] wrapped = crypt(Cipher.ENCRYPT_MODE, masterKey, keyNonce, id, dataKey);
        byte[] ciphertext = crypt(Cipher.ENCRYPT_MODE, dataKey, contentNonce, id, plain);

        Files.createDirectories(root);
        Path destination = path(id);
        Path temporary = Files.createTempFile(root, ".upload-", ".tmp");
        try {
            Files.write(temporary, ciphertext);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) remove(destination);
                }
            });
        } finally {
            remove(temporary);
        }
        return new Envelope(keyId, wrapped, keyNonce, contentNonce);
    }

    byte[] read(UUID id, long size, Envelope envelope) throws IOException, GeneralSecurityException {
        if (!keyId.equals(envelope.keyId())) throw new GeneralSecurityException("Unavailable key");
        Path blob = path(id);
        if (size < 0 || size > MAX_BYTES || Files.size(blob) != size + 16) {
            throw new GeneralSecurityException("Invalid encrypted document size");
        }
        byte[] key = crypt(Cipher.DECRYPT_MODE, masterKey, envelope.keyNonce(), id, envelope.wrappedKey());
        return crypt(Cipher.DECRYPT_MODE, key, envelope.contentNonce(), id, Files.readAllBytes(blob));
    }

    Path path(UUID id) { return root.resolve(id.toString()); }

    private byte[] crypt(int mode, byte[] key, byte[] nonce, UUID id, byte[] input)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(id.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher.doFinal(input);
    }

    private void remove(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(EncryptedFiles.class).warn("Could not clean encrypted storage");
        }
    }

    record Envelope(String keyId, byte[] wrappedKey, byte[] keyNonce, byte[] contentNonce) {}
}
