#pragma once
#include <rime_api.h>
#include <cstddef>
#include <cstring>

namespace direct_rime {
#ifdef RIME_EVO_CODE_CHOICES
// The Zhongzhou tab ABI and the EVO ABI use the same slots immediately
// after free_candidate_preview. Size checks for individual members alone
// cannot distinguish these incompatible signatures.
struct LegacyTabs {
    Bool (*read)(RimeSessionId, size_t, char***, size_t**, int**, size_t*);
    void (*free)(char**, size_t*, int*, size_t);
    Bool (*candidateCode)(RimeSessionId, size_t, char***, size_t*, size_t*);
    void (*freeCandidateCode)(char**, size_t);
    Bool (*select)(RimeSessionId, size_t, const char*, size_t);
    Bool (*clear)(RimeSessionId);
};

inline LegacyTabs legacyTabs(const RimeApi* api) {
    LegacyTabs tabs{};
    constexpr auto offset = offsetof(RimeApi, get_code_choices);
    constexpr auto minimumSize = static_cast<int>(offset + sizeof(tabs) - sizeof(api->data_size));
    // Zhongzhou appends set_log_handler after clear_tabs, so its table can be
    // longer than the six tab slots while still ending before edit_candidate.
    // An EVO table exposing edit_candidate is larger and must not be decoded as
    // legacy tabs because the shared slots have incompatible signatures.
    constexpr auto maximumSize = static_cast<int>(offsetof(RimeApi, edit_candidate) - sizeof(api->data_size));
    if (api->data_size >= minimumSize && api->data_size <= maximumSize)
        std::memcpy(&tabs, reinterpret_cast<const char*>(api) + offset, sizeof(tabs));
    return tabs;
}

inline bool evoExtensions(const RimeApi* api) {
    return RIME_API_AVAILABLE(api, edit_candidate) &&
        RIME_API_AVAILABLE(api, get_code_choices) && RIME_API_AVAILABLE(api, free_code_choices);
}
#else
struct LegacyTabs {
    decltype(RimeApi::get_input_tabs) read;
    decltype(RimeApi::free_input_tabs) free;
    decltype(RimeApi::select_tab) select;
    decltype(RimeApi::clear_tabs) clear;
};

inline LegacyTabs legacyTabs(const RimeApi* api) {
    // With the legacy SDK, do not interpret a longer EVO API as legacy tabs.
    if (api->data_size != sizeof(RimeApi) - sizeof(api->data_size)) return {};
    return {api->get_input_tabs, api->free_input_tabs, api->select_tab, api->clear_tabs};
}
#endif
}
