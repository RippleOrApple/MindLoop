package com.interview.prep.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

@Service
public class ModelSettings {
    private final JdbcTemplate db;
    private final String defaultUrl;
    private final String defaultModel;
    private final Path keyFile;
    private final SecureRandom random = new SecureRandom();
    private byte[] master;

    record Connection(String url, String model, String apiKey, String style) {}
    public record View(String llmProvider, String llmBaseUrl, String llmModel, boolean hasApiKey, String interviewerStyle) {}

    /** 读取配置默认值，现有环境密钥可继续使用。 */
    public ModelSettings(JdbcTemplate db, @Value("${mindloop.llm-base-url}") String url,
                         @Value("${mindloop.llm-model}") String model,
                         @Value("${mindloop.master-key-file:data/master.key}") String keyFile) {
        this.db = db;
        this.defaultUrl = url;
        this.defaultModel = model;
        this.keyFile = Path.of(keyFile);
    }

    /** 提供不含密钥内容的配置视图。 */
    public View view() throws Exception {
        var rows = db.queryForList("SELECT llm_base_url,llm_model,api_key_cipher,interviewer_style FROM user_config WHERE user_id=1");
        if (rows.isEmpty()) return view(defaultUrl, defaultModel, environmentKey() != null, "strict");
        var row = rows.get(0);
        String url = (String) row.get("llm_base_url");
        String stored = (String) row.get("api_key_cipher");
        boolean hasKey = stored == null ? defaultUrl.replaceAll("/+$", "").equals(url) && environmentKey() != null
            : !stored.isEmpty();
        return view(url, (String) row.get("llm_model"), hasKey, (String) row.get("interviewer_style"));
    }

    /** 将已配置的连接转换为对外展示字段。 */
    private View view(String url, String model, boolean hasKey, String style) {
        String host = URI.create(url).getHost();
        return new View("api.commandcode.ai".equalsIgnoreCase(host) ? "command-code" : "openai-compatible",
            url, model, hasKey, style);
    }

    /** 保存模型设置，加密新密钥且禁止将旧密钥转发到新地址。 */
    @Transactional
    public View update(String url, String model, String style, String key, boolean clear) throws Exception {
        url = validateUrl(url);
        model = model.strip();
        if (!List.of("strict","friendly","deep").contains(style)) throw new IllegalArgumentException("面试官风格无效");
        var previous = db.queryForList("SELECT llm_base_url,api_key_cipher FROM user_config WHERE user_id=1");
        String stored = null;
        if (!clear && key != null && !key.isBlank()) stored = "v1:" + crypt(key.strip(), true, url);
        else if (clear) stored = "";
        else if (!previous.isEmpty() && url.equals(previous.get(0).get("llm_base_url"))) {
            stored = (String) previous.get(0).get("api_key_cipher");
        }
        if (previous.isEmpty()) {
            db.update("""
                INSERT INTO user_config (user_id,llm_provider,llm_base_url,llm_model,api_key_cipher,interviewer_style)
                VALUES (1,?,?,?,?,?)
                """, "openai-compatible", url, model, stored, style);
        } else {
            db.update("""
                UPDATE user_config SET llm_base_url=?,llm_model=?,api_key_cipher=?,interviewer_style=?,
                  updated_at=CURRENT_TIMESTAMP WHERE user_id=1
                """, url, model, stored, style);
        }
        return view();
    }

    /** 校验接口地址，供保存设置和测试未保存的设置共用。 */
    private String validateUrl(String input) {
        String url = input.strip().replaceAll("/+$", "");
        URI endpoint;
        try { endpoint = URI.create(url); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("接口地址格式无效"); }
        String host = endpoint.getHost();
        boolean loopback = List.of("127.0.0.1","localhost","[::1]").contains(host == null ? "" : host.toLowerCase(java.util.Locale.ROOT));
        boolean validScheme = "https".equalsIgnoreCase(endpoint.getScheme()) || (loopback && "http".equalsIgnoreCase(endpoint.getScheme()));
        if (host == null || !validScheme || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("请输入有效的 HTTPS 接口地址，本机可使用 HTTP");
        }
        return url;
    }

    /** 测试表单连接，已保存的密钥只能用于原地址。 */
    Connection preview(String address, String model, String key, boolean clear) throws Exception {
        String url = validateUrl(address);
        String secret = clear || key == null ? "" : key.strip();
        if (secret.isEmpty() && !clear) {
            var current = connection();
            if (url.equals(current.url().replaceAll("/+$", ""))) secret = current.apiKey();
        }
        if (secret == null || secret.isBlank()) throw new IllegalArgumentException("请填写此接口对应的模型密钥");
        return new Connection(url, model.strip(), secret, "strict");
    }

    /** 获取当前模型连接信息，环境密钥只允许用于其配置的地址。 */
    Connection connection() throws Exception {
        var rows = db.queryForList("SELECT llm_base_url,llm_model,api_key_cipher,interviewer_style FROM user_config WHERE user_id=1");
        if (rows.isEmpty()) return new Connection(defaultUrl, defaultModel, environmentKey(), "strict");
        var row = rows.get(0);
        String url = (String) row.get("llm_base_url");
        String stored = (String) row.get("api_key_cipher");
        String key = stored == null ? (defaultUrl.replaceAll("/+$","").equals(url) ? environmentKey() : null)
            : stored.isEmpty() ? null : crypt(stored.substring(3), false, url);
        return new Connection(url, (String) row.get("llm_model"), key, (String) row.get("interviewer_style"));
    }

    /** 查找环境变量或本地 .env 中原有的模型密钥。 */
    private String environmentKey() throws Exception {
        for (String name : List.of("CMD_API_KEY","DEEPSEEK_API_KEY")) {
            String key = System.getenv(name);
            if (key != null && !key.isBlank()) return key;
        }
        Path path = Files.exists(Path.of(".env")) ? Path.of(".env") : Path.of("../.env");
        if (!Files.isRegularFile(path)) return null;
        String text = Files.readString(path).replace("\uFEFF","").strip();
        if (text.isBlank()) return null;
        if (!text.contains("\n") && !text.contains("=") && !text.startsWith("#")) return text;
        for (String line : text.split("\\R")) {
            String entry = line.strip();
            if (entry.startsWith("CMD_API_KEY=") || entry.startsWith("DEEPSEEK_API_KEY=")) {
                String key = entry.substring(entry.indexOf('=')+1).strip().replace("\"","").replace("'","");
                if (!key.isBlank()) return key;
            }
        }
        return null;
    }

    /** 使用 AES-256-GCM 加解密，将密钥绑定到接口地址。 */
    private String crypt(String value, boolean encrypt, String url) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] input = encrypt ? value.getBytes(StandardCharsets.UTF_8) : Base64.getDecoder().decode(value);
        byte[] iv = encrypt ? new byte[12] : Arrays.copyOf(input,12);
        if (encrypt) random.nextBytes(iv);
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(masterKey(encrypt),"AES"), new GCMParameterSpec(128,iv));
        cipher.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        if (!encrypt) return new String(cipher.doFinal(input,12,input.length-12),StandardCharsets.UTF_8);
        byte[] ciphertext = cipher.doFinal(input);
        byte[] output = Arrays.copyOf(iv,iv.length+ciphertext.length);
        System.arraycopy(ciphertext,0,output,iv.length,ciphertext.length);
        return Base64.getEncoder().encodeToString(output);
    }

    /** 读取环境主密钥，或首次加密时在本地新建 32 字节密钥文件。 */
    private synchronized byte[] masterKey(boolean create) throws Exception {
        if (master != null) return master;
        String configured = System.getenv("MINDLOOP_MASTER_KEY");
        Path path = keyFile;
        byte[] key;
        if (configured != null && !configured.isBlank()) key = Base64.getDecoder().decode(configured);
        else {
            if (!Files.exists(path) && create) {
                Files.createDirectories(path.getParent());
                byte[] generated = new byte[32];
                random.nextBytes(generated);
                try {
                    if (Files.getFileStore(path.getParent()).supportsFileAttributeView("posix")) {
                        Files.createFile(path, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                            java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
                        Files.write(path, generated);
                    } else Files.write(path, generated, StandardOpenOption.CREATE_NEW);
                } catch (FileAlreadyExistsException ignored) { }
            }
            if (!Files.exists(path)) throw new IllegalStateException("缺少模型配置主密钥");
            key = Files.readAllBytes(path);
        }
        if (key.length != 32) throw new IllegalStateException("模型配置主密钥必须是 32 字节");
        master = key;
        return master;
    }
}
