#include <jni.h>
#include <llama.h>
#include <whisper.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace {
std::mutex engine;
std::string bytes(JNIEnv * env, jbyteArray input) {
    std::string out(env->GetArrayLength(input), '\0');
    env->GetByteArrayRegion(input, 0, static_cast<jsize>(out.size()), reinterpret_cast<jbyte *>(out.data()));
    return out;
}
jbyteArray result(JNIEnv * env, const std::string & text) {
    auto output = env->NewByteArray(static_cast<jsize>(text.size()));
    if (output) env->SetByteArrayRegion(output, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return output;
}
void fail(JNIEnv * env, const char * text) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), text);
}
int workers(jint threads) { return std::clamp(static_cast<int>(threads), 1, 4); }
void quiet(ggml_log_level, const char *, void *) {}

std::string chat_prompt(const llama_model * model, const std::string & request) {
    char arch[32]{};
    llama_model_meta_val_str(model, "general.architecture", arch, sizeof(arch));
    if (std::string_view(arch) == "gemma4") {
        // Close the Gemma 4 reasoning channel before generating the answer.
        return "<|turn>user\n" + request + "<turn|>\n<|turn>model\n<|channel>thought\n<channel|>";
    }
    if (const char * tmpl = llama_model_chat_template(model, nullptr)) {
        const llama_chat_message message{"user", request.c_str()};
        const int required = llama_chat_apply_template(tmpl, &message, 1, true, nullptr, 0);
        if (required > 0) {
            std::string formatted(required + 1, '\0');
            const int size = llama_chat_apply_template(tmpl, &message, 1, true, formatted.data(), formatted.size());
            if (size > 0 && size <= required) {
                formatted.resize(size);
                return formatted;
            }
        }
    }
    return request;
}

struct TextSession {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> context{nullptr, llama_free};
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_ir_hesabyar_app_LocalInference_openTextNative(JNIEnv * env, jobject, jbyteArray file, jint threads) {
    std::lock_guard<std::mutex> guard(engine);
    try {
        static std::once_flag initialized;
        std::call_once(initialized, [] { llama_log_set(quiet, nullptr); llama_backend_init(); });
        const auto path = bytes(env, file);
        auto session = std::make_unique<TextSession>();
        auto modelParams = llama_model_default_params();
        modelParams.n_gpu_layers = 0;
        session->model.reset(llama_model_load_from_file(path.c_str(), modelParams));
        if (!session->model) throw std::runtime_error("Text model could not be loaded.");
        auto params = llama_context_default_params();
        params.n_ctx = 2048;
        params.n_batch = 256;
        params.n_threads = workers(threads);
        params.n_threads_batch = workers(threads);
        session->context.reset(llama_init_from_model(session->model.get(), params));
        if (!session->context) throw std::runtime_error("Not enough memory to start the text model.");
        return reinterpret_cast<jlong>(session.release());
    } catch (const std::exception & error) {
        fail(env, error.what());
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_ir_hesabyar_app_LocalInference_closeTextNative(JNIEnv *, jobject, jlong handle) {
    std::lock_guard<std::mutex> guard(engine);
    delete reinterpret_cast<TextSession *>(handle);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ir_hesabyar_app_LocalInference_generateNative(
    JNIEnv * env, jobject, jlong handle, jbyteArray input, jbyteArray rules, jint limit) {
    std::lock_guard<std::mutex> guard(engine);
    try {
        auto & session = *reinterpret_cast<TextSession *>(handle);
        auto * ctx = session.context.get();
        llama_memory_clear(llama_get_memory(ctx), true);
        const auto prompt = chat_prompt(session.model.get(), bytes(env, input));
        const auto * vocab = llama_model_get_vocab(session.model.get());
        const int count = -llama_tokenize(vocab, prompt.data(), prompt.size(), nullptr, 0, true, true);
        if (count <= 0 || count > 1690) throw std::runtime_error("The request is too long for the local context.");
        std::vector<llama_token> tokens(count);
        if (llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), count, true, true) != count)
            throw std::runtime_error("Tokenization failed.");
        for (int i = 0; i < count; i += 256) {
            if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, std::min(256, count - i))) != 0)
                throw std::runtime_error("The model could not process the request.");
        }
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
        const auto syntax = bytes(env, rules);
        auto * grammar = llama_sampler_init_grammar(vocab, syntax.c_str(), "root");
        if (!grammar) throw std::runtime_error("The response grammar could not be initialized.");
        llama_sampler_chain_add(sampler.get(), grammar);
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        std::string output;
        for (int i = 0; i <= limit; ++i) {
            const auto * logits = llama_get_logits_ith(ctx, -1);
            const auto * best = std::max_element(logits, logits + llama_vocab_n_tokens(vocab));
            auto token = static_cast<llama_token>(best - logits);
            llama_token_data candidate{token, *best, 0.0f};
            llama_token_data_array single{&candidate, 1, -1, false};
            llama_sampler_apply(grammar, &single);
            if (std::isfinite(candidate.logit)) llama_sampler_accept(grammar, token);
            else token = llama_sampler_sample(sampler.get(), ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) return result(env, output);
            if (i == limit) break;
            char piece[512];
            const int length = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
            if (length < 0) throw std::runtime_error("A model token is too large.");
            output.append(piece, length);
            if (llama_decode(ctx, llama_batch_get_one(&token, 1)) != 0)
                throw std::runtime_error("The model could not finish the response.");
        }
        throw std::runtime_error("The model response exceeded its limit.");
    } catch (const std::exception & error) {
        fail(env, error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ir_hesabyar_app_LocalInference_voiceNative(JNIEnv * env, jobject, jbyteArray file, jshortArray input, jint threads) {
    std::lock_guard<std::mutex> guard(engine);
    try {
        whisper_log_set(quiet, nullptr);
        const auto path = bytes(env, file);
        auto options = whisper_context_default_params();
        options.use_gpu = false;
        std::unique_ptr<whisper_context, decltype(&whisper_free)> ctx(
            whisper_init_from_file_with_params(path.c_str(), options), whisper_free);
        if (!ctx) throw std::runtime_error("Speech model could not be loaded.");
        if (!whisper_is_multilingual(ctx.get())) throw std::runtime_error("A multilingual speech model is required for Persian.");
        const int count = env->GetArrayLength(input);
        if (!count) return result(env, "");
        if (count > 16000 * 30) throw std::runtime_error("Recording is too long.");
        std::vector<jshort> pcm(count);
        env->GetShortArrayRegion(input, 0, count, pcm.data());
        std::vector<float> audio(count);
        std::transform(pcm.begin(), pcm.end(), audio.begin(), [](jshort x) { return x / 32768.0f; });
        auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.language = "fa";
        params.n_threads = workers(threads);
        params.no_context = true;
        params.print_progress = false;
        params.print_timestamps = false;
        params.print_realtime = false;
        if (whisper_full(ctx.get(), params, audio.data(), count) != 0)
            throw std::runtime_error("Speech transcription failed.");
        std::string output;
        for (int i = 0; i < whisper_full_n_segments(ctx.get()); ++i) output += whisper_full_get_segment_text(ctx.get(), i);
        return result(env, output);
    } catch (const std::exception & error) {
        fail(env, error.what());
        return nullptr;
    }
}
