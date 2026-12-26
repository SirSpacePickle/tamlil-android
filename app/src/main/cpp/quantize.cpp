// Trimmed copy of whisper.cpp/examples/quantize/quantize.cpp, used to shrink the downloaded
// f16 model on the phone. MIT License, Copyright (c) 2023-2026 The ggml authors (full text: LICENSE).
#include "ggml.h"
#include "common-ggml.h"

#include <cstdio>
#include <fstream>
#include <string>
#include <vector>

bool tamlil_quantize(const std::string & fname_inp, const std::string & fname_out, ggml_ftype ftype) {
    // initialise f16 tables
    {
        struct ggml_init_params params = { 0, NULL, false };
        struct ggml_context * ctx = ggml_init(params);
        ggml_free(ctx);
    }

    std::ifstream finp(fname_inp, std::ios::binary);
    if (!finp) return false;
    std::ofstream fout(fname_out, std::ios::binary);
    if (!fout) return false;

    uint32_t magic;
    finp.read((char *) &magic, sizeof(magic));
    if (magic != GGML_FILE_MAGIC) return false;
    fout.write((char *) &magic, sizeof(magic));

    // hparams: 11 int32 values, the last one is ftype
    int32_t hp[11];
    finp.read((char *) hp, sizeof(hp));
    if (!finp) return false;
    const int32_t ftype_dst = GGML_QNT_VERSION * GGML_QNT_VERSION_FACTOR + ftype;
    hp[10] = ftype_dst;
    fout.write((char *) hp, sizeof(hp));

    // mel filters
    {
        int32_t n_mel, n_fft;
        finp.read((char *) &n_mel, sizeof(n_mel));
        finp.read((char *) &n_fft, sizeof(n_fft));
        fout.write((char *) &n_mel, sizeof(n_mel));
        fout.write((char *) &n_fft, sizeof(n_fft));
        std::vector<float> data((size_t) n_mel * n_fft);
        finp.read((char *) data.data(), data.size() * sizeof(float));
        fout.write((char *) data.data(), data.size() * sizeof(float));
    }

    // vocab
    {
        int32_t n_vocab = 0;
        finp.read((char *) &n_vocab, sizeof(n_vocab));
        fout.write((char *) &n_vocab, sizeof(n_vocab));
        char word[129];
        for (int i = 0; i < n_vocab; i++) {
            uint32_t len;
            finp.read((char *) &len, sizeof(len));
            if (!finp || len >= sizeof(word)) return false;
            fout.write((char *) &len, sizeof(len));
            finp.read(word, len);
            fout.write(word, len);
        }
    }

    const std::vector<std::string> to_skip = {
        "encoder.conv1.bias",
        "encoder.conv2.bias",
        "encoder.positional_embedding",
        "decoder.positional_embedding",
    };

    if (!ggml_common_quantize_0(finp, fout, ftype, { ".*" }, to_skip)) return false;

    fout.flush();
    return fout.good();
}
