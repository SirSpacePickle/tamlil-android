# Adds a per-computation-step hook to whisper.cpp so the app can show real encoder progress
# (and cancel mid-encoder). Applied idempotently at configure time.
set(F "${WHISPER_DIR}/src/whisper.cpp")
file(READ "${F}" SRC)
string(FIND "${SRC}" "tamlil_extra_bufts" FOUND)
if (FOUND EQUAL -1)
    string(REPLACE
"static bool ggml_graph_compute_helper(
      ggml_backend_sched_t   sched,"
"// tamlil: called by the CPU backend after every graph node (thread 0); may return true to abort
extern \"C\" { ggml_abort_callback tamlil_step_cb = nullptr; }

static bool ggml_graph_compute_helper(
      ggml_backend_sched_t   sched," SRC "${SRC}")
    string(REPLACE
"        if (fn_set_n_threads) {
            fn_set_n_threads(backend, n_threads);
        }
    }

    const bool t = (ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS);"
"        if (fn_set_n_threads) {
            fn_set_n_threads(backend, n_threads);
        }
        auto * fn_set_abort = (ggml_backend_set_abort_callback_t) ggml_backend_reg_get_proc_address(reg, \"ggml_backend_set_abort_callback\");
        if (fn_set_abort) {
            fn_set_abort(backend, tamlil_step_cb, nullptr);
        }
    }

    const bool t = (ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS);" SRC "${SRC}")
    # choose which CPU weight-rearranging buffer types to use (they cost load time, save compute time)
    string(REPLACE
"        ggml_backend_buffer_type_t * extra_bufts = get_extra_bufts_fn(cpu_dev);
        while (extra_bufts && *extra_bufts) {
            buft_list.emplace_back(cpu_dev, *extra_bufts);
            ++extra_bufts;
        }"
"        ggml_backend_buffer_type_t * extra_bufts = get_extra_bufts_fn(cpu_dev);
        while (extra_bufts && *extra_bufts) {
            const char * nm = ggml_backend_buft_name(*extra_bufts);
            const bool kleidi = nm && strstr(nm, \"KLEIDI\");
            // tamlil_extra_bufts: 1 = all, 0 = none, 2 = KleidiAI only, 3 = all except KleidiAI
            const bool use = tamlil_extra_bufts == 1 || (tamlil_extra_bufts == 2 && kleidi) || (tamlil_extra_bufts == 3 && !kleidi);
            if (use) buft_list.emplace_back(cpu_dev, *extra_bufts);
            ++extra_bufts;
        }" SRC "${SRC}")
    string(REPLACE
"using buft_list_t = std::vector<std::pair<ggml_backend_dev_t, ggml_backend_buffer_type_t>>;"
"using buft_list_t = std::vector<std::pair<ggml_backend_dev_t, ggml_backend_buffer_type_t>>;
extern \"C\" { int tamlil_extra_bufts = 1; }" SRC "${SRC}")
    string(FIND "${SRC}" "fn_set_abort(backend, tamlil_step_cb" OK)
    string(FIND "${SRC}" "tamlil_extra_bufts == 1" OK2)
    if (OK EQUAL -1 OR OK2 EQUAL -1)
        message(FATAL_ERROR "tamlil: could not patch whisper.cpp (upstream changed?)")
    endif()
    file(WRITE "${F}" "${SRC}")
    message(STATUS "tamlil: patched whisper.cpp with per-step hook")
endif()
