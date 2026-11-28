package com.keynode.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import android.util.Base64

class Vault(context: Context) : SQLiteOpenHelper(context,"keynode.db",null,1) {
 override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT,site TEXT,username TEXT,password TEXT,note TEXT)") }
 override fun onUpgrade(db: SQLiteDatabase,oldVersion:Int,newVersion:Int) {}
 fun list(): List<Entry> { val c=readableDatabase.rawQuery("SELECT id,title,site,username,password,note FROM entries ORDER BY title",null); val out=mutableListOf<Entry>(); while(c.moveToNext()) out.add(Entry(c.getLong(0),decrypt(c.getString(1)),decrypt(c.getString(2)),decrypt(c.getString(3)),decrypt(c.getString(4)),decrypt(c.getString(5)))); c.close(); return out }
 fun save(e:Entry) { val v= writableDatabase; if(e.id==0L) v.execSQL("INSERT INTO entries(title,site,username,password,note) VALUES(?,?,?,?,?)",arrayOf(enc(e.title),enc(e.site),enc(e.username),enc(e.password),enc(e.note))) else v.execSQL("UPDATE entries SET title=?,site=?,username=?,password=?,note=? WHERE id=?",arrayOf(enc(e.title),enc(e.site),enc(e.username),enc(e.password),enc(e.note),e.id)) }
 fun delete(id:Long) { writableDatabase.delete("entries","id=?",arrayOf(id.toString())) }
 private fun enc(s:String):String= encrypt(s)
 private fun encrypt(s:String):String { val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key()); val bytes=c.iv+c.doFinal(s.toByteArray()); return Base64.encodeToString(bytes,Base64.NO_WRAP) }
 private fun decrypt(s:String):String=try { val b=Base64.decode(s,Base64.NO_WRAP); val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12))); String(c.doFinal(b.copyOfRange(12,b.size))) }catch(_:Exception){""}
 private fun key():SecretKey { val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}; if(!ks.containsAlias("KeyNodeVault")){val kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore"); kg.init(KeyGenParameterSpec.Builder("KeyNodeVault",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build()); kg.generateKey() }; return ks.getKey("KeyNodeVault",null) as SecretKey }
 companion object { fun hashPin(pin:String,salt:String):String { val spec=PBEKeySpec(pin.toCharArray(),Base64.decode(salt,Base64.NO_WRAP),210000,256); val key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec); return Base64.encodeToString(key.encoded,Base64.NO_WRAP) } }
}
data class Entry(val id:Long=0,val title:String,val site:String,val username:String,val password:String,val note:String="")
