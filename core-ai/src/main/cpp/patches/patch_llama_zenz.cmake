# Idempotent patch for upstream llama.cpp to support zenz-v3.1-xsmall's
# 'gpt2-small-japanese-char' character-level byte BPE pre-tokenizer.
# Usage: cmake -DLLAMA_SRC_DIR=/path/to/llama_cpp-src -P patch_llama_zenz.cmake

if(NOT DEFINED LLAMA_SRC_DIR)
    message(FATAL_ERROR "LLAMA_SRC_DIR must be defined")
endif()

set(VOCAB_H "${LLAMA_SRC_DIR}/src/llama-vocab.h")
set(VOCAB_CPP "${LLAMA_SRC_DIR}/src/llama-vocab.cpp")

if(NOT EXISTS "${VOCAB_H}" OR NOT EXISTS "${VOCAB_CPP}")
    message(FATAL_ERROR "llama-vocab sources not found under ${LLAMA_SRC_DIR}")
endif()

# 1. Patch src/llama-vocab.h
file(READ "${VOCAB_H}" VOCAB_H_CONTENT)
string(FIND "${VOCAB_H_CONTENT}" "LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR" HAS_ENUM)
if(HAS_ENUM EQUAL -1)
    set(ENUM_ANCHOR "    LLAMA_VOCAB_PRE_TYPE_BILGE             = 69,")
    set(ENUM_REPLACE "${ENUM_ANCHOR}\n    LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR = 70,")
    string(FIND "${VOCAB_H_CONTENT}" "${ENUM_ANCHOR}" ANCHOR_POS)
    if(ANCHOR_POS EQUAL -1)
        message(FATAL_ERROR "Failed to locate enum anchor in ${VOCAB_H}")
    endif()
    string(REPLACE "${ENUM_ANCHOR}" "${ENUM_REPLACE}" VOCAB_H_CONTENT "${VOCAB_H_CONTENT}")
    file(WRITE "${VOCAB_H}" "${VOCAB_H_CONTENT}")
    message(STATUS "[KeyVoice] Patched llama-vocab.h with LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR")
endif()

# 2. Patch src/llama-vocab.cpp
file(READ "${VOCAB_CPP}" VOCAB_CPP_CONTENT)
string(FIND "${VOCAB_CPP_CONTENT}" "LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR" HAS_CPP)
if(HAS_CPP EQUAL -1)
    # 2a. Pre-tokenizer case in llama_vocab_get_bpe_pre
    set(CASE_ANCHOR "        case LLAMA_VOCAB_PRE_TYPE_WHITESPACE:")
    set(CASE_REPLACE "        case LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR:\n            // Character-level byte BPE handled directly in llm_tokenizer_bpe_session::tokenize\n            res.byte_encode = true;\n            break;\n${CASE_ANCHOR}")
    string(FIND "${VOCAB_CPP_CONTENT}" "${CASE_ANCHOR}" POS1)
    if(POS1 EQUAL -1)
        message(FATAL_ERROR "Failed to locate bpe_pre switch anchor in ${VOCAB_CPP}")
    endif()
    string(REPLACE "${CASE_ANCHOR}" "${CASE_REPLACE}" VOCAB_CPP_CONTENT "${VOCAB_CPP_CONTENT}")

    # 2b. Character-level splitting + half-width space -> full-width space normalization in tokenize()
    set(TOK_ANCHOR "        } else if (tok_pre == LLAMA_VOCAB_PRE_TYPE_RAON) {")
    set(TOK_REPLACE "        } else if (tok_pre == LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR) {\n            for (const uint32_t cpt : unicode_cpts_from_utf8(text)) {\n                if (cpt == '\\r' || cpt == '\\n') {\n                    continue;\n                }\n                const uint32_t norm_cpt = (cpt == ' ') ? 0x3000 : cpt;\n                const std::string utf8 = unicode_cpt_to_utf8(norm_cpt);\n                std::string encoded;\n                encoded.reserve(utf8.size() * 2);\n                for (const unsigned char ch : utf8) {\n                    encoded += unicode_byte_to_utf8(ch);\n                }\n                word_collection.push_back(std::move(encoded));\n            }\n${TOK_ANCHOR}")
    string(FIND "${VOCAB_CPP_CONTENT}" "${TOK_ANCHOR}" POS2)
    if(POS2 EQUAL -1)
        message(FATAL_ERROR "Failed to locate tokenize anchor in ${VOCAB_CPP}")
    endif()
    string(REPLACE "${TOK_ANCHOR}" "${TOK_REPLACE}" VOCAB_CPP_CONTENT "${VOCAB_CPP_CONTENT}")

    # 2c. Recognize tokenizer.ggml.pre = "gpt2-small-japanese-char"
    set(LOAD_ANCHOR "            } else if (\n                tokenizer_pre == \"zonos3\") {")
    set(LOAD_REPLACE "            } else if (\n                tokenizer_pre == \"gpt2-small-japanese-char\") {\n                pre_type = LLAMA_VOCAB_PRE_TYPE_GPT2_SMALL_JAPANESE_CHAR;\n                clean_spaces = false;\n${LOAD_ANCHOR}")
    string(FIND "${VOCAB_CPP_CONTENT}" "${LOAD_ANCHOR}" POS3)
    if(POS3 EQUAL -1)
        message(FATAL_ERROR "Failed to locate tokenizer_pre loader anchor in ${VOCAB_CPP}")
    endif()
    string(REPLACE "${LOAD_ANCHOR}" "${LOAD_REPLACE}" VOCAB_CPP_CONTENT "${VOCAB_CPP_CONTENT}")

    file(WRITE "${VOCAB_CPP}" "${VOCAB_CPP_CONTENT}")
    message(STATUS "[KeyVoice] Patched llama-vocab.cpp for gpt2-small-japanese-char")
endif()
