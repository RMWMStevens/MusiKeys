// Calls into Java from any thread. A thread that was not attached to Java is detached again, as JNI asks of a
// thread before it ends. A template, so the tests run it on the computer with a stand-in for the Java machine.
#pragma once

namespace musikeys {

// Runs `call` with this thread's `Env`. `version` is the JNI version asked for; JNI's "ok" is 0.
template <class Env, class Vm, class Call>
void withJavaThread(Vm& vm, int version, Call call) {
    Env* env = nullptr;
    const bool attached = vm.GetEnv(reinterpret_cast<void**>(&env), version) == 0;
    if (!attached && vm.AttachCurrentThread(&env, nullptr) != 0) return;
    call(env);
    if (!attached) vm.DetachCurrentThread();
}

}  // namespace musikeys
