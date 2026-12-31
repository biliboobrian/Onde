package app.onde.server

import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Erreur dont le message est destiné à l'utilisateur. */
class Fail(val status: HttpStatusCode, message: String) : Exception(message)

/**
 * Comptes sur invitation. Session par cookie HttpOnly de 180 jours, prolongée à l'usage. Mots de passe hachés
 * (PBKDF2) ; jetons de session gardés en base sous forme d'empreinte. Le jeton d'une invitation y reste en clair
 * tant qu'elle n'a pas servi, pour que son lien puisse être recopié ; il est effacé à l'inscription.
 */
class Auth(private val db: Db, setupToken: String?) {
    private val random = SecureRandom()
    private val failures = ConcurrentHashMap<String, MutableList<Long>>()

    /** Jeton du lien d'inscription du premier compte, valable tant qu'aucun compte n'existe. */
    private val setup = setupToken?.takeIf { it.isNotBlank() } ?: token()

    init {
        if (noAccount()) LoggerFactory.getLogger("comptes").info("Aucun compte : crée le premier (administrateur) avec le lien /#/inscription/{}", setup)
    }

    private fun noAccount() = db.query("SELECT 1 FROM users LIMIT 1") { 1 }.isEmpty()
    private fun token() = ByteArray(24).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun derive(password: String, salt: ByteArray, rounds: Int) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded

    private fun protect(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val b64 = Base64.getEncoder()
        return "pbkdf2$$ROUNDS$${b64.encodeToString(salt)}$${b64.encodeToString(derive(password, salt, ROUNDS))}"
    }

    private fun matches(password: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4) return false
        val expected = Base64.getDecoder().decode(parts[3])
        return MessageDigest.isEqual(expected, derive(password, Base64.getDecoder().decode(parts[2]), parts[1].toInt()))
    }

    /** Compte de la session du navigateur, ou null. */
    fun user(call: ApplicationCall): User? {
        val token = call.request.cookies[COOKIE] ?: return null
        val now = System.currentTimeMillis()
        val (user, expires, seen) = db.query(
            "SELECT u.id, u.name, u.admin, s.expires, u.seen FROM sessions s JOIN users u ON u.id = s.user WHERE s.hash = ? AND s.expires > ?", hash(token), now,
        ) { Triple(User(it.getLong(1), it.getString(2), it.getInt(3) != 0), it.getLong(4), it.getLong(5)) }.firstOrNull() ?: return null
        // Dernière visite du compte, pour l'administrateur : notée à cinq minutes près, pas à chaque requête.
        if (now - seen > TimeUnit.MINUTES.toMillis(5)) db.update("UPDATE users SET seen = ? WHERE id = ?", now, user.id)
        // Prolongée au fil des visites, sans écrire en base à chaque requête.
        if (expires - now < LIFE - TimeUnit.DAYS.toMillis(7)) {
            db.update("UPDATE sessions SET expires = ? WHERE hash = ?", now + LIFE, hash(token))
            cookie(call, token)
        }
        return user
    }

    private fun cookie(call: ApplicationCall, token: String, life: Long = LIFE) = call.response.cookies.append(
        Cookie(
            COOKIE, token, maxAge = (life / 1000).toInt(), path = "/", httpOnly = true,
            secure = call.request.headers["X-Forwarded-Proto"] == "https", extensions = mapOf("SameSite" to "Lax"),
        )
    )

    private fun open(call: ApplicationCall, user: Long) {
        val token = token()
        db.update("DELETE FROM sessions WHERE expires < ?", System.currentTimeMillis())
        db.update("INSERT INTO sessions(hash, user, expires) VALUES (?, ?, ?)", hash(token), user, System.currentTimeMillis() + LIFE)
        cookie(call, token)
    }

    fun login(call: ApplicationCall, ip: String, name: String, password: String): User {
        val now = System.currentTimeMillis()
        val recent = failures.getOrPut(ip) { mutableListOf() }
        synchronized(recent) {
            recent.removeAll { it < now - TimeUnit.MINUTES.toMillis(10) }
            if (recent.size >= 10) throw Fail(HttpStatusCode.TooManyRequests, "Trop d'essais : patiente quelques minutes")
        }
        val found = db.query("SELECT id, name, admin, pass FROM users WHERE name = ?", name.trim()) {
            User(it.getLong(1), it.getString(2), it.getInt(3) != 0) to it.getString(4)
        }.firstOrNull()
        if (found == null || !matches(password, found.second)) {
            synchronized(recent) { recent += now }
            db.event("login_failed", null, "Identifiant « ${name.trim().take(32)} » depuis $ip")
            throw Fail(HttpStatusCode.Unauthorized, "Identifiant ou mot de passe incorrect")
        }
        open(call, found.first.id)
        db.event("login", found.first.name)
        return found.first
    }

    fun logout(call: ApplicationCall) {
        call.request.cookies[COOKIE]?.let { db.update("DELETE FROM sessions WHERE hash = ?", hash(it)) }
        cookie(call, "", 0)
    }

    /** État d'un lien d'inscription : valable ou non, s'il crée un administrateur, et si c'est le premier compte. */
    fun invite(token: String): JSONObject {
        val first = noAccount() && MessageDigest.isEqual(token.toByteArray(), setup.toByteArray())
        val admin = db.query("SELECT admin FROM invites WHERE hash = ? AND used_by IS NULL AND expires > ?", hash(token), System.currentTimeMillis()) { it.getInt(1) != 0 }.firstOrNull()
        return JSONObject().put("valid", first || admin != null).put("admin", first || admin == true).put("first", first)
    }

    fun register(call: ApplicationCall, token: String, rawName: String, password: String): User = db.tx {
        val name = rawName.trim()
        val state = invite(token)
        if (!state.getBoolean("valid")) throw Fail(HttpStatusCode.Forbidden, "Ce lien d'invitation n'est plus valable")
        if (name.length !in 2..32) throw Fail(HttpStatusCode.BadRequest, "L'identifiant doit faire de 2 à 32 caractères")
        check(password)
        if (db.query("SELECT 1 FROM users WHERE name = ?", name) { 1 }.isNotEmpty()) throw Fail(HttpStatusCode.Conflict, "Cet identifiant est déjà pris")
        val admin = state.getBoolean("admin")
        val id = db.insert("INSERT INTO users(name, pass, admin, created) VALUES (?, ?, ?, ?)", name, protect(password), admin, System.currentTimeMillis())
        db.update("UPDATE invites SET used_by = ?, token = NULL WHERE hash = ?", name, hash(token))
        open(call, id)
        db.event("register", name, if (admin) "Nouveau compte administrateur" else "Nouveau compte")
        User(id, name, admin)
    }

    private fun check(password: String) {
        if (password.length < 8) throw Fail(HttpStatusCode.BadRequest, "Le mot de passe doit faire au moins 8 caractères")
    }

    fun changePassword(user: User, old: String, new: String) {
        val stored = db.query("SELECT pass FROM users WHERE id = ?", user.id) { it.getString(1) }.first()
        if (!matches(old, stored)) throw Fail(HttpStatusCode.Forbidden, "Mot de passe actuel incorrect")
        check(new)
        db.update("UPDATE users SET pass = ? WHERE id = ?", protect(new), user.id)
        db.event("password", user.name, "Mot de passe changé")
    }

    /** Nouveau lien d'invitation, à usage unique, valable 30 jours. Avec [admin], le compte créé sera administrateur. */
    fun newInvite(user: User, admin: Boolean = false): String = token().also {
        if (admin && !user.admin) throw Fail(HttpStatusCode.Forbidden, "Réservé à l'administrateur")
        val now = System.currentTimeMillis()
        db.update("INSERT INTO invites(hash, creator, created, expires, admin, token) VALUES (?, ?, ?, ?, ?, ?)", hash(it), user.id, now, now + TimeUnit.DAYS.toMillis(30), admin, it)
        db.event("invite", user.name, if (admin) "Invitation d'administrateur créée" else "Invitation créée")
    }

    /**
     * Invitations créées par [user], ou par tout le monde avec [all]. Le jeton n'est donné que si le lien peut
     * encore servir ; les invitations créées avant qu'il soit gardé n'en ont pas.
     */
    fun invites(user: User, all: Boolean = false): JSONArray {
        val now = System.currentTimeMillis()
        return JSONArray(
            db.query(
                """SELECT i.rowid, i.created, i.expires, i.used_by, i.admin, i.token, u.name FROM invites i JOIN users u ON u.id = i.creator
                   WHERE ? OR i.creator = ? ORDER BY i.created DESC LIMIT 100""", all, user.id,
            ) {
                val usable = it.getString(4) == null && it.getLong(3) > now
                JSONObject().put("id", it.getLong(1)).put("created", it.getLong(2)).put("expires", it.getLong(3)).put("usedBy", it.getString(4) ?: JSONObject.NULL)
                    .put("admin", it.getInt(5) != 0).put("token", it.getString(6)?.takeIf { _ -> usable } ?: JSONObject.NULL).put("creator", it.getString(7))
            }
        )
    }

    /** Supprime une invitation : son lien ne fonctionne plus. Chacun les siennes, l'administrateur toutes. */
    fun deleteInvite(user: User, id: Long) {
        if (db.update("DELETE FROM invites WHERE rowid = ? AND (? OR creator = ?)", id, user.admin, user.id) == 0) throw Fail(HttpStatusCode.NotFound, "Invitation introuvable")
        db.event("invite", user.name, "Invitation supprimée")
    }

    fun users() = JSONArray(
        db.query("SELECT id, name, admin, created, seen FROM users ORDER BY created") {
            JSONObject().put("id", it.getLong(1)).put("name", it.getString(2)).put("admin", it.getInt(3) != 0).put("created", it.getLong(4)).put("seen", it.getLong(5))
        }
    )

    /** Donne ou retire les droits d'administrateur. Personne ne change les siens : il reste ainsi toujours un administrateur. */
    fun setAdmin(admin: User, id: Long, value: Boolean) {
        if (id == admin.id) throw Fail(HttpStatusCode.BadRequest, "Tu ne peux pas changer tes propres droits")
        val name = db.userName(id) ?: throw Fail(HttpStatusCode.NotFound, "Compte introuvable")
        db.update("UPDATE users SET admin = ? WHERE id = ?", value, id)
        db.event("role", admin.name, if (value) "« $name » devient administrateur" else "« $name » n'est plus administrateur")
    }

    fun delete(admin: User, id: Long) {
        if (id == admin.id) throw Fail(HttpStatusCode.BadRequest, "Tu ne peux pas supprimer ton propre compte")
        val name = db.userName(id) ?: return
        db.update("DELETE FROM users WHERE id = ?", id)
        db.event("user_deleted", admin.name, "Compte « $name » supprimé")
    }

    private companion object {
        const val COOKIE = "onde_session"
        const val ROUNDS = 210_000
        val LIFE = TimeUnit.DAYS.toMillis(180)
    }
}
