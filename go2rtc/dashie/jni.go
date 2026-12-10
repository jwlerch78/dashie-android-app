package main

/*
#include <jni.h>
static const char* dashie_utf(JNIEnv* env, jstring s) { return (*env)->GetStringUTFChars(env, s, 0); }
static void dashie_release(JNIEnv* env, jstring s, const char* c) { (*env)->ReleaseStringUTFChars(env, s, c); }
*/
import "C"

// JNI entry for com.dashieapp.Dashie.halite.smarthome.relay.Go2rtcNative.start (a @JvmStatic external fun). Renaming
// that class or package breaks this symbol: the load still succeeds and the call throws UnsatisfiedLinkError, which
// Go2rtcService reports as a DROP.
//
//export Java_com_dashieapp_Dashie_halite_smarthome_relay_Go2rtcNative_start
func Java_com_dashieapp_Dashie_halite_smarthome_relay_Go2rtcNative_start(env *C.JNIEnv, _ C.jclass, cfg C.jstring) C.jint {
	c := C.dashie_utf(env, cfg)
	defer C.dashie_release(env, cfg, c)
	return C.jint(Go2rtcStart((*C.char)(c)))
}
