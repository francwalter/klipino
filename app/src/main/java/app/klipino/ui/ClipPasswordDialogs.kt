package app.klipino.ui

import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.klipino.R
import app.klipino.core.ClipCipher
import app.klipino.core.MAX_CLIP_PASSWORD_LENGTH
import app.klipino.core.MAX_CLIP_REMINDER_LENGTH

object ClipPasswordDialogs {
    fun encrypt(activity: Context, text: String, done: (String, String?) -> Unit) {
        val password = field(activity, R.string.clip_password, MAX_CLIP_PASSWORD_LENGTH, true)
        val confirmation = field(activity, R.string.clip_confirm_password, MAX_CLIP_PASSWORD_LENGTH, true)
        val reminder = field(activity, R.string.clip_reminder_optional, MAX_CLIP_REMINDER_LENGTH, false)
        val content = column(activity).apply {
            addView(password)
            addView(confirmation, spacing(activity))
            addView(reminder, spacing(activity))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.clip_encrypt_title)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clip_encrypt, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val first = password.text.toString()
                if (first.isEmpty()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                if (first != confirmation.text.toString()) {
                    confirmation.error = activity.getString(R.string.clip_password_mismatch)
                    confirmation.requestFocus()
                    return@setOnClickListener
                }
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                val secret = first.toCharArray()
                val hint = reminder.text.toString().takeIf { it.isNotEmpty() }
                Thread({
                    val encrypted = try {
                        ClipCipher.encrypt(text, secret)
                    } catch (_: Exception) {
                        null
                    }
                    Handler(Looper.getMainLooper()).post {
                        if (!dialog.isShowing) return@post
                        if (encrypted == null) {
                            button.isEnabled = true
                            Toast.makeText(activity, R.string.clip_encrypt_failed, Toast.LENGTH_LONG).show()
                        } else {
                            password.setText("")
                            confirmation.setText("")
                            dialog.dismiss()
                            done(encrypted, hint)
                        }
                    }
                }, "clip-encryption").start()
            }
        }
        dialog.show()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        password.requestFocus()
    }

    fun unlock(activity: Context, ciphertext: String, reminder: String?,
        done: (String,ClipCipher.PasswordSession) -> Unit,cancelled: () -> Unit = {}) {
        val password = field(activity, R.string.clip_password, MAX_CLIP_PASSWORD_LENGTH, true)
        val reminderText = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(activity.getColor(R.color.muted))
            textSize = 14f
            setPadding(0, dp(activity, 12), 0, 0)
        }
        val content = column(activity).apply {
            addView(password)
            addView(reminderText)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.clip_unlock_title)
            .setView(content)
            .setNegativeButton(R.string.cancel) { _, _ -> cancelled() }
            .setPositiveButton(R.string.unlock, null)
            .create()
        dialog.setOnCancelListener { cancelled() }
        var failures = 0
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.isEnabled = false
                val secret = password.text.toString().toCharArray()
                Thread({
                    val session=ClipCipher.PasswordSession(secret)
                    var plain: String? = null
                    var wrong = false
                    try {
                        plain = ClipCipher.decrypt(ciphertext, secret)
                    } catch (_: ClipCipher.WrongPasswordException) {
                        wrong = true
                    } catch (_: Exception) {
                        // A malformed saved envelope is not a password failure.
                    } finally {
                        secret.fill('\u0000')
                    }
                    Handler(Looper.getMainLooper()).post {
                        if (!dialog.isShowing) { session.close();return@post }
                        button.isEnabled = true
                        password.setText("")
                        when {
                            plain != null -> {
                                dialog.dismiss()
                                done(plain!!,session)
                            }
                            wrong -> {
                                session.close()
                                failures++
                                Toast.makeText(activity, R.string.clip_wrong_password, Toast.LENGTH_SHORT).show()
                                if (failures >= 3) {
                                    if (reminder.isNullOrEmpty()) dialog.dismiss()
                                    else {
                                        reminderText.text = activity.getString(R.string.clip_password_reminder, reminder)
                                        reminderText.visibility = View.VISIBLE
                                        failures = 0
                                    }
                                }
                            }
                            else -> {
                                session.close()
                                Toast.makeText(activity, R.string.clip_decrypt_failed, Toast.LENGTH_LONG).show()
                                dialog.dismiss()
                            }
                        }
                    }
                }, "clip-decryption").start()
            }
        }
        dialog.show()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        password.requestFocus()
    }

    private fun field(activity: Context, hint: Int, limit: Int, secret: Boolean) = EditText(activity).apply {
        this.hint = activity.getString(hint)
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(limit))
        inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        textSize = 16f
        setTextColor(activity.getColor(R.color.ink))
        setHintTextColor(activity.getColor(R.color.muted))
        setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12))
    }

    private fun column(activity: Context) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(activity, 24), dp(activity, 4), dp(activity, 24), dp(activity, 4))
    }

    private fun spacing(activity: Context) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(activity, 8) }

    private fun dp(activity: Context, value: Int) = (value * activity.resources.displayMetrics.density).toInt()
}
