#include <jni.h>
#include <vector>
#include <string>
#include <cmath>

static std::vector<float> currentFlowBuffer;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_raulramirezc_oscar_native_OscarEngine_nativeLoadProfile(
        JNIEnv* env,
        jobject /* this */,
        jstring internalStoragePath) {
    const char* path = env->GetStringUTFChars(internalStoragePath, nullptr);
    std::string profileDir(path);
    env->ReleaseStringUTFChars(internalStoragePath, path);

    // Simulación de onda respiratoria (25Hz durante 1 hora = 90,000 muestras)
    currentFlowBuffer.resize(90000);
    for (size_t i = 0; i < currentFlowBuffer.size(); ++i) {
        currentFlowBuffer[i] = std::sin(static_cast<float>(i) * 0.05f) * 30.0f;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_raulramirezc_oscar_native_OscarEngine_nativeGetFlowDirectBuffer(
        JNIEnv* env,
        jobject /* this */) {
    if (currentFlowBuffer.empty()) return nullptr;
    return env->NewDirectByteBuffer(
        currentFlowBuffer.data(),
        currentFlowBuffer.size() * sizeof(float)
    );
}