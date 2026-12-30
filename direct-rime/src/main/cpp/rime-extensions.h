/* SPDX-License-Identifier: LGPL-2.1-or-later */
#pragma once
#include <rime_api.h>
#include <cstddef>
#include <cstring>
#include <type_traits>

/*
 * The Zhongzhou (slim) SDK and the EVO SDK describe different tails of RimeApi.
 * Everything up to free_candidate_preview is identical in both tables, so the
 * extension slots start right after it on either header even though the named
 * members differ. Address those slots by offset and gate every read on
 * data_size, exactly like RIME_STRUCT_HAS_MEMBER does, so one binary can serve
 * the bundled engine, a Zhongzhou plugin and an EVO plugin at runtime.
 */
namespace direct_rime {

using Ptr = void (*)();

constexpr size_t rimeApiExtensionBase() {
    return offsetof(RimeApi, free_candidate_preview) + sizeof(void*);
}
constexpr size_t kEvoSlotCount = 30;

// Highest byte offset an engine may publish in its extension tail.
constexpr size_t rimeApiExtensionBytes() {
    return rimeApiExtensionBase() + kEvoSlotCount * sizeof(void*);
}

// Slot order of the EVO table, starting at rimeApiExtensionBase().
enum EvoSlot : size_t {
    kEvoGetCodeChoices = 0,
    kEvoFreeCodeChoices,
    kEvoSelectCodeChoice,
    kEvoGetTypeOption,
    kEvoSelectTypeOption,
    kEvoGetTypeOptions,
    kEvoFreeTypeOptions,
    kEvoEditCandidate,
    kEvoGetDeploymentResult,
    kEvoFreeDeploymentResult,
    kEvoGetInitialSchema,
    kEvoPrewarmSchema,
    kEvoFreeStringList,
    kEvoReleasePrewarm,
    kEvoDeploymentHasOtherFailure,
    kEvoSelectSwitch,
    kEvoGetSettings,
    kEvoGetSetting,
    kEvoFreeSettingValues,
    kEvoSelectSetting,
    kEvoGetSettingInfo,
    kEvoGetCodeChoiceDetails,
    kEvoFreeCodeChoiceDetails,
    kEvoPrepareCodeChoiceLayers,
    kEvoPrewarmSchemaWithCodeChoices,
    kEvoPrewarmSchemaInterruptible,
    kEvoReservedCodeChoiceLayer,
    kEvoGetCodeChoiceGraph,
    kEvoFreeCodeChoiceGraph,
    kEvoSetInputWithCaret
};

// Bytes of the struct that the loaded engine actually populated.
inline size_t rimeApiDataEnd(const RimeApi* api) {
    if (!api || api->data_size <= 0) return api ? sizeof(api->data_size) : 0;
    return sizeof(api->data_size) + static_cast<size_t>(api->data_size);
}

inline Ptr rimeApiSlot(const RimeApi* api, size_t index) {
    const size_t offset = rimeApiExtensionBase() + index * sizeof(void*);
    Ptr slot = nullptr;
    if (rimeApiDataEnd(api) >= offset + sizeof(slot))
        std::memcpy(&slot, reinterpret_cast<const char*>(api) + offset, sizeof(slot));
    return slot;
}

}  // namespace direct_rime

#ifndef RIME_EVO_CODE_CHOICES
// Declared by the EVO rime_api.h; repeated here so this file also builds against
// the slim SDK. Field order and types follow the EVO header exactly.
typedef struct rime_string_list_t {
    size_t size;
    char** list;
} RimeStringList;

typedef struct rime_code_choice_t {
    size_t start;
    size_t end;
    char* label;
    char* replacement;
} RimeCodeChoice;

typedef struct rime_type_option_t {
    char* option;
    char* label;
    Bool selected;
} RimeTypeOption;

typedef enum rime_setting_mode_t {
    kRimeSettingBoolean = 0,
    kRimeSettingSingle = 1,
    kRimeSettingMultiple = 2
} RimeSettingMode;

typedef struct rime_setting_value_t {
    char* value;
    char* label;
    Bool selected;
} RimeSettingValue;

typedef struct rime_code_choice_detail_t {
    RimeCodeChoice choice;
    char* display_code;
} RimeCodeChoiceDetail;

typedef struct rime_code_choice_node_t {
    RimeCodeChoiceDetail detail;
    Bool primary;
} RimeCodeChoiceNode;

typedef struct rime_code_choice_relation_t {
    size_t parent;
    size_t child;
    char* display_code;
} RimeCodeChoiceRelation;

typedef struct rime_code_choice_graph_t {
    size_t editable_start;
    size_t num_nodes;
    RimeCodeChoiceNode* nodes;
    size_t num_relations;
    RimeCodeChoiceRelation* relations;
} RimeCodeChoiceGraph;

typedef struct rime_deployment_result_t {
    Bool success;
    RimeStringList schema_ids;
    RimeStringList successful_schemas;
    RimeStringList failed_schemas;
} RimeDeploymentResult;
#endif

namespace direct_rime {

struct EvoApi {
    Bool (*get_code_choices)(RimeSessionId, RimeCodeChoice**, size_t*);
    void (*free_code_choices)(RimeCodeChoice*, size_t);
    Bool (*select_code_choice)(RimeSessionId, size_t, size_t, const char*);
    Bool (*get_type_option)(RimeSessionId, const char*, const char*, char*, size_t);
    Bool (*select_type_option)(RimeSessionId, const char*, const char*, const char*);
    Bool (*get_type_options)(RimeSessionId, const char*, const char*, RimeTypeOption**, size_t*);
    void (*free_type_options)(RimeTypeOption*, size_t);
    Bool (*edit_candidate)(RimeSessionId, size_t, Bool, const char*);
    Bool (*get_deployment_result)(RimeDeploymentResult*);
    void (*free_deployment_result)(RimeDeploymentResult*);
    Bool (*get_initial_schema)(char*, size_t);
    Bool (*prewarm_schema)(const char*, RimeStringList*);
    void (*free_string_list)(RimeStringList*);
    void (*release_prewarm)();
    Bool (*deployment_has_other_failure)();
    Bool (*select_switch)(RimeSessionId, const char*, Bool);
    Bool (*get_settings)(const char*, RimeStringList*);
    Bool (*get_setting)(RimeSessionId, const char*, const char*, RimeSettingMode*,
                        RimeSettingValue**, size_t*);
    void (*free_setting_values)(RimeSettingValue*, size_t);
    Bool (*select_setting)(RimeSessionId, const char*, const char*, const char* const*, size_t);
    Bool (*get_setting_info)(const char*, const char*, char*, size_t, Bool*);
    Bool (*get_code_choice_details)(RimeSessionId, RimeCodeChoiceDetail**, size_t*);
    void (*free_code_choice_details)(RimeCodeChoiceDetail*, size_t);
    Bool (*prepare_code_choice_layers)(RimeSessionId);
    Bool (*prewarm_schema_with_code_choices)(const char*, RimeStringList*);
    Bool (*prewarm_schema_interruptible)(const char*, RimeStringList*, Bool,
                                         Bool (*)(void*), void*);
    Ptr reserved_code_choice_layer;  // retired development slot
    Bool (*get_code_choice_graph)(RimeSessionId, size_t, RimeCodeChoiceGraph*);
    void (*free_code_choice_graph)(RimeCodeChoiceGraph*);
    Bool (*set_input_with_caret)(RimeSessionId, const char*, size_t);
};
static_assert(sizeof(EvoApi) == kEvoSlotCount * sizeof(void*),
              "EvoApi must mirror the flat pointer table of the EVO RimeApi tail");

inline EvoApi evoApi(const RimeApi* api) {
    EvoApi result{};
    auto* bytes = reinterpret_cast<char*>(&result);
    for (size_t index = 0; index < kEvoSlotCount; ++index) {
        const Ptr slot = rimeApiSlot(api, index);
        std::memcpy(bytes + index * sizeof(Ptr), &slot, sizeof(slot));
    }
    return result;
}

// True when the loaded engine exposes the EVO candidate/code-choice tail.
inline bool evoExtensions(const RimeApi* api) {
    const auto evo = evoApi(api);
    return evo.get_code_choices && evo.free_code_choices && evo.edit_candidate;
}

struct LegacyTabs {
    Bool (*read)(RimeSessionId, size_t, char***, size_t**, int**, size_t*);
    void (*free)(char**, size_t*, int*, size_t);
    Bool (*candidateCode)(RimeSessionId, size_t, char***, size_t*, size_t*);
    void (*freeCandidateCode)(char**, size_t);
    Bool (*select)(RimeSessionId, size_t, const char*, size_t);
    Bool (*clear)(RimeSessionId);
};

// Zhongzhou exposes six tab slots at the same offsets EVO uses for its code choices.
inline LegacyTabs legacyTabs(const RimeApi* api) {
    LegacyTabs tabs{};
    if (!api) return tabs;
    constexpr auto offset = rimeApiExtensionBase();
    const auto minimum = static_cast<int>(offset + sizeof(tabs) - sizeof(api->data_size));
    if (api->data_size < minimum) return tabs;
    // A table reaching edit_candidate is an EVO tail; its shared slots are not tabs.
    const auto evoTail =
        static_cast<int>(offset + (kEvoEditCandidate + 1) * sizeof(void*) - sizeof(api->data_size));
    if (api->data_size >= evoTail) return tabs;
    std::memcpy(&tabs, reinterpret_cast<const char*>(api) + offset, sizeof(tabs));
    return tabs;
}

// Publishing helpers: only table owners (tests and probes) write extension slots,
// and they must provide an object at least rimeApiExtensionBytes() long.
inline void rimeApiSetSlot(RimeApi* api, size_t index, Ptr slot) {
    const size_t offset = rimeApiExtensionBase() + index * sizeof(void*);
    std::memcpy(reinterpret_cast<char*>(api) + offset, &slot, sizeof(slot));
    const auto required = static_cast<int>(offset + sizeof(void*) - sizeof(api->data_size));
    if (api->data_size < required) api->data_size = required;
}

inline void rimeApiClearExtensions(RimeApi* api) {
    std::memset(reinterpret_cast<char*>(api) + rimeApiExtensionBase(), 0,
                kEvoSlotCount * sizeof(void*));
    api->data_size = static_cast<int>(rimeApiExtensionBase() - sizeof(api->data_size));
}

inline void rimeApiSetLegacyTabs(RimeApi* api, const LegacyTabs& tabs) {
    constexpr auto offset = rimeApiExtensionBase();
    std::memcpy(reinterpret_cast<char*>(api) + offset, &tabs, sizeof(tabs));
    api->data_size = static_cast<int>(offset + sizeof(tabs) - sizeof(api->data_size));
}

// Backing storage for probes and tests that must publish an EVO tail. A slim
// RimeApi is smaller than the EVO table, so the object needs the larger size.
struct ApiStorage {
    alignas(void*) unsigned char bytes[
        rimeApiExtensionBytes() < sizeof(RimeApi) ? sizeof(RimeApi) : rimeApiExtensionBytes()]{};
    RimeApi* api() { return reinterpret_cast<RimeApi*>(bytes); }
    const RimeApi* api() const { return reinterpret_cast<const RimeApi*>(bytes); }
};

// Test/probe table owner: a slim RimeApi plus room for the EVO extension tail.
// Slots 0-5 land on the tab members the slim header declares at the same
// offsets, exactly as a real EVO table does.
struct PublishedApi : RimeApi {
    void* extensionTail[kEvoSlotCount]{};
};
static_assert(sizeof(PublishedApi) >= rimeApiExtensionBytes(),
              "the published table must hold the whole extension tail");

// Test/probe helper: publish a typed callback; pass a plain function pointer.
// Passing nullptr clears the slot, mirroring a table that omits the call. The
// null case is a separate overload: comparing a lambda or function to nullptr
// is always true and GCC rejects it under -Waddress.
template<class F>
inline void rimeApiSetHandler(RimeApi* api, size_t index, F handler) {
    static_assert(!std::is_same_v<std::decay_t<F>, std::nullptr_t>,
                  "pass nullptr to clear an extension slot");
    // Unary plus decays a captureless lambda to the plain function pointer.
    const auto entry = +handler;
    static_assert(sizeof(entry) == sizeof(Ptr), "extension slots hold function pointers");
    Ptr slot = nullptr;
    std::memcpy(&slot, &entry, sizeof(slot));
    rimeApiSetSlot(api, index, slot);
}

inline void rimeApiSetHandler(RimeApi* api, size_t index, std::nullptr_t) {
    rimeApiSetSlot(api, index, nullptr);
}

}  // namespace direct_rime
