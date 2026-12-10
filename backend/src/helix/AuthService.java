package helix;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class AuthService {
    private static final long TWO_HOURS = 7_200_000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final int ITERATIONS = 600_000;
    private final FileStore store;
    private final Rows<Session> sessions = new Rows<>(new Session[500]);
    private final String dummyHash = hash("unused-demo-credential");

    private record Session(String token, int userId, long expiresAt) {}

    AuthService(FileStore store) { this.store = store; }

    void register(String name, String rawEmail, String password) {
        name = StudyService.required(name, "Name", 120);
        String email = normalize(rawEmail);
        int at = email.indexOf('@');
        if (email.length() > 254 || at <= 0 || at == email.length() - 1 || at != email.lastIndexOf('@')
                || email.chars().anyMatch(Character::isWhitespace)) {
            throw new InvalidInputException("Enter a valid email address.");
        }
        if (password.length() < 8 || password.length() > 256) {
            throw new InvalidInputException("Password must have 8 to 256 characters.");
        }
        Data data = store.data;
        for (int i = 0; i < data.organizations.size(); i++) {
            if (data.organizations.get(i).domain().equals(email.substring(at + 1))) {
                throw new InvalidInputException("Use your organization account.");
            }
        }
        if (findEmail(email) != null) throw new InvalidInputException("This email is already registered.");
        data.users.requireRoom(1);
        data.users.add(new PersonalStudent(data.id(), email, name, hash(password)));
        store.save();
    }

    String login(String email, String password) {
        if (password.length() > 256) throw new AuthenticationException("Invalid email or password.");
        User user = findEmail(normalize(email));
        boolean valid = matches(password, user == null ? dummyHash : user.passwordHash);
        if (!valid || user == null) throw new AuthenticationException("Invalid email or password.");
        long now = System.currentTimeMillis();
        cleanExpired(now);
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String token = HEX.formatHex(bytes);
        sessions.add(new Session(token, user.id, now + TWO_HOURS));
        return identity(user, token);
    }

    User require(String token) {
        long now = System.currentTimeMillis();
        cleanExpired(now);
        for (int i = 0; i < sessions.size(); i++) {
            Session session = sessions.get(i);
            if (!session.token().equals(token)) continue;
            for (int j = 0; j < store.data.users.size(); j++) {
                User user = store.data.users.get(j);
                if (user.id != session.userId()) continue;
                sessions.set(i, new Session(token, user.id, now + TWO_HOURS));
                return user;
            }
        }
        throw new AuthenticationException("Sign in to continue.");
    }

    void logout(String token) {
        require(token);
        for (int i = 0; i < sessions.size(); i++) {
            if (!sessions.get(i).token().equals(token)) continue;
            sessions.remove(i);
            return;
        }
    }

    private void cleanExpired(long now) {
        for (int i = sessions.size() - 1; i >= 0; i--) {
            if (sessions.get(i).expiresAt() <= now) sessions.remove(i);
        }
    }

    private User findEmail(String email) {
        for (int i = 0; i < store.data.users.size(); i++) {
            User user = store.data.users.get(i);
            if (user.email.equals(email)) return user;
        }
        return null;
    }

    static String identity(User user, String token) {
        String tokenField = token == null ? "" : ",\"token\":" + Json.quote(token);
        return "{\"name\":" + Json.quote(user.name) + ",\"accountType\":" + Json.quote(user.role().name())
                + ",\"email\":" + Json.quote(user.email) + ",\"dashboardPage\":" + Json.quote(user.dashboard()) + ",\"canCreateCourse\":"
                + user.canCreateCourse() + tokenField + "}";
    }

    private static String normalize(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2-sha256$" + ITERATIONS + "$" + HEX.formatHex(salt) + "$"
                + HEX.formatHex(derive(password, salt, ITERATIONS));
    }

    private static boolean matches(String password, String stored) {
        String[] fields = stored.split("\\$", -1);
        if (fields.length != 4 || !"pbkdf2-sha256".equals(fields[0])) return false;
        byte[] calculated = derive(password, HEX.parseHex(fields[2]), Integer.parseInt(fields[1]));
        return MessageDigest.isEqual(calculated, HEX.parseHex(fields[3]));
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("PBKDF2 is unavailable.", error);
        } finally {
            spec.clearPassword();
        }
    }
}
