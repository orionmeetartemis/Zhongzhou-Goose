/* SPDX-License-Identifier: LGPL-2.1-or-later */
#include "engine.h"
#include <stdexcept>
#include "rime-extensions.h"
#include <algorithm>
#include <stdexcept>
#include <string_view>
#include <utility>

namespace direct_rime {
namespace {
#ifdef RIME_EVO_CODE_CHOICES
template<class F> struct Cleanup {
    F run;
    ~Cleanup() { run(); }
};
template<class F> Cleanup(F) -> Cleanup<F>;

std::string text(const char* value) { return value ? value : ""; }
#endif
}

bool Engine::candidateEditAvailable() {
    owner();
#ifdef RIME_CANDIDATE_EDIT_ACTIONS
    return gate(generation_) == Ready && !sessionNoLearning_ && evoExtensions(api_);
#else
    return false;
#endif
}

int Engine::candidateEditMask(int64_t generation, int64_t revision, int index, bool global) {
    owner();
    if (index < 0 || gate(generation) != Ready || revision != revision_) return 0;
#ifdef RIME_CANDIDATE_EDIT_ACTIONS
    if (!candidateEditAvailable()) return 0;
    const bool filtered = !strokeSequence_.empty();
    const auto target = filtered ? strokeTarget(index, !global) : std::optional<size_t>(index);
    if (!target) return 0;
    // The same page/global mapping as action 14/15. Bits match DirectRimeCandidateSequence IDs.
    const auto allowed = [&](const char* action) {
        return api_->edit_candidate(session_, *target, !filtered && !global, action);
    };
    int mask = 0;
    if (allowed("can_auto_delete")) mask |= 1 << 5;
    if (allowed("can_manual_up")) mask |= 1 << 2;
    if (allowed("can_manual_down")) mask |= 1 << 3;
    if (allowed("can_manual_delete")) mask |= 1 << 4;
    return mask;
#else
    (void)global;
    return 0;
#endif
}

bool Engine::schemaSwitchSelectionAvailable() {
    owner();
#ifdef RIME_SCHEMA_SWITCH_SELECTION
    return started_ && evoExtensions(api_) && RIME_API_AVAILABLE(api_, select_switch);
#else
    return false;
#endif
}

bool Engine::nativeSettingsAvailable() {
    owner();
#ifdef RIME_EVO_SETTINGS
    return started_ && !api_->is_maintenance_mode() && !deployFailed_.load() &&
        evoExtensions(api_) && RIME_API_AVAILABLE(api_, get_settings) &&
        RIME_API_AVAILABLE(api_, free_string_list) && RIME_API_AVAILABLE(api_, get_setting) &&
        RIME_API_AVAILABLE(api_, free_setting_values) && RIME_API_AVAILABLE(api_, get_setting_info) &&
        RIME_API_AVAILABLE(api_, select_setting);
#else
    return false;
#endif
}

std::vector<std::vector<std::string>> Engine::runtimeSettings(const std::string& schema) {
    owner();
    std::vector<std::vector<std::string>> rows;
#ifdef RIME_EVO_SETTINGS
    if (!started_ || api_->is_maintenance_mode() || deployFailed_.load())
        throw std::runtime_error("输入引擎正在准备或不可用");
    if (!nativeSettingsAvailable()) return rows;
    if (!hasDeployedSchema(schema)) throw std::runtime_error("输入方案配置已改变");
    // EVO's ConfigComponent caches weak references. Hold a schema Config for the
    // entire enumeration so get_settings/get_setting_info/get_setting reuse its
    // ConfigData instead of repeatedly parsing the compiled YAML. The public API
    // still resolves every descriptor and value; do not duplicate its semantics.
    const bool canClose = RIME_API_AVAILABLE(api_, config_close);
    RimeConfig schemaConfig{};
    const bool schemaPinned = canClose && RIME_API_AVAILABLE(api_, schema_open) &&
        api_->schema_open(schema.c_str(), &schemaConfig);
    Cleanup closeSchema{[&] { if (schemaPinned) api_->config_close(&schemaConfig); }};

    RimeStringList groups{};
    if (!api_->get_settings(schema.c_str(), &groups)) throw std::runtime_error("无法读取输入方案设置");
    Cleanup freeGroups{[&] { api_->free_string_list(&groups); }};
    if (groups.size && !groups.list) throw std::runtime_error("输入方案设置列表无效");
    const auto session = gate(generation_) == Ready && !sessionNoLearning_ ? session_ : 0;
    RimeConfig userConfig{};
    const bool userPinned = canClose && RIME_API_AVAILABLE(api_, user_config_open) &&
        api_->user_config_open("user", &userConfig);
    Cleanup closeUser{[&] { if (userPinned) api_->config_close(&userConfig); }};
    rows.reserve(groups.size);
    for (size_t i = 0; i < groups.size; ++i) {
        const auto group = text(groups.list[i]);
        char label[4096]{};
        Bool fixed = False;
        if (!api_->get_setting_info(schema.c_str(), group.c_str(), label, sizeof(label), &fixed))
            throw std::runtime_error("无法读取输入方案设置说明");
        RimeSettingMode mode{};
        RimeSettingValue* values = nullptr;
        size_t count = 0;
        if (!api_->get_setting(session, schema.c_str(), group.c_str(), &mode, &values, &count))
            throw std::runtime_error("无法读取输入方案设置值");
        Cleanup freeValues{[&] { api_->free_setting_values(values, count); }};
        if (!values || !count || mode < kRimeSettingBoolean || mode > kRimeSettingMultiple)
            throw std::runtime_error("输入方案设置值无效");
        std::vector<std::string> row{group, label, std::to_string(mode), fixed ? "1" : "0"};
        for (size_t j = 0; j < count; ++j) {
            const auto& item = values[j];
            row.insert(row.end(), {text(item.value), text(item.label), item.selected ? "1" : "0"});
        }
        rows.push_back(std::move(row));
    }
#else
    (void)schema;
#endif
    return rows;
}

bool Engine::selectRuntimeSetting(const std::string& schema, const std::string& group,
                                  const std::vector<std::string>& values) {
    owner();
#ifdef RIME_EVO_SETTINGS
    if (!nativeSettingsAvailable()) return false;
    std::vector<const char*> selected;
    for (const auto& value : values) selected.push_back(value.c_str());
    const auto session = gate(generation_) == Ready && !sessionNoLearning_ ? session_ : 0;
    if (!api_->select_setting(session, schema.c_str(), group.c_str(), selected.data(), selected.size()))
        return false;
    invalidateStatusCache();
    clearCodeChoices();
    ++optionsRevision_;
    return true;
#else
    (void)schema;
    (void)group;
    (void)values;
    return false;
#endif
}

void Engine::prepareCodeChoices() {
#ifdef RIME_EVO_CODE_CHOICE_PREPARE
    if (session_ && evoExtensions(api_) && RIME_API_AVAILABLE(api_, prepare_code_choice_layers))
        api_->prepare_code_choice_layers(session_);
#endif
}

bool Engine::setCodeChoiceReadable(bool readable) {
    owner();
    if (codeChoiceReadable_ == readable) return false;
    codeChoiceReadable_ = readable;
    ++tabsRevision_;
    return true;
}

void Engine::clearCodeChoices() {
#ifdef RIME_EVO_CODE_CHOICE_GRAPH
    picker_ = {};
#endif
    selectedCodePrefix_.clear();
}

bool Engine::readCodeChoices(const Snapshot& snapshot, std::vector<Tab>& tabs, ChoiceRefresh refresh) {
#ifdef RIME_EVO_CODE_CHOICE_GRAPH
    if (hasCodeChoiceGraph(api_)) {
        if (snapshot.preedit.empty() || !snapshot.commit.empty()) clearCodeChoices();
        if (!snapshot.preedit.empty()) tabs = positionedTabs(refresh);
        return true;
    }
#else
    (void)refresh;
#endif
#ifdef RIME_EVO_CODE_CHOICE_DETAILS
    if (!evoExtensions(api_)) return false;
    if (snapshot.preedit.empty() || !RIME_API_AVAILABLE(api_, select_code_choice)) {
        clearCodeChoices();
        return true;
    }

    const auto raw = text(api_->get_input(session_));
    if (!snapshot.commit.empty() || raw.compare(0, selectedCodePrefix_.size(), selectedCodePrefix_) != 0)
        clearCodeChoices();
    const auto append = [&](const RimeCodeChoice& choice, const char* display) {
        if (choice.start >= choice.end || choice.end > raw.size()) return;
        const auto boundary = [&](size_t pos) {
            return pos == raw.size() || (static_cast<unsigned char>(raw[pos]) & 0xc0) != 0x80;
        };
        if (!boundary(choice.start) || !boundary(choice.end)) return;
        auto replacement = text(choice.replacement);
        auto label = text(choice.label);
        auto alias = text(display);
        std::u16string decoded;
        if (alias == label || !utf16(alias, decoded)) alias.clear();
        if (label.empty() || replacement.empty() || !utf16(label, decoded) ||
            !utf16(replacement, decoded)) return;
        tabs.push_back({std::move(label), 0, choice.start, choice.end, std::move(replacement), std::move(alias)});
    };
    size_t count = 0;
    if (RIME_API_AVAILABLE(api_, get_code_choice_details) &&
        RIME_API_AVAILABLE(api_, free_code_choice_details)) {
        RimeCodeChoiceDetail* choices = nullptr;
        if (api_->get_code_choice_details(session_, &choices, &count)) {
            Cleanup free{[&] { api_->free_code_choice_details(choices, count); }};
            for (size_t i = 0; choices && i < count; ++i)
                append(choices[i].choice, choices[i].display_code);
        }
    } else {
        RimeCodeChoice* choices = nullptr;
        if (api_->get_code_choices(session_, &choices, &count)) {
            Cleanup free{[&] { api_->free_code_choices(choices, count); }};
            for (size_t i = 0; choices && i < count; ++i) append(choices[i], nullptr);
        }
    }
    // Prefer the next unresolved code after the previous pick.
    if (!selectedCodePrefix_.empty()) {
        std::stable_partition(tabs.begin(), tabs.end(),
            [&](const Tab& choice) { return choice.end > selectedCodePrefix_.size(); });
    }
    return true;
#else
    (void)snapshot;
    (void)tabs;
    return false;
#endif
}

bool Engine::selectCodeChoice(int index) {
    if (index < 0 || static_cast<size_t>(index) >= tabs_.size()) return false;
    const auto& tab = tabs_[index];
#ifdef RIME_EVO_CODE_CHOICE_GRAPH
    if (hasCodeChoiceGraph(api_)) return applyCodeChoice(tab);
#endif
#ifdef RIME_EVO_CODE_CHOICES
    if (evoExtensions(api_) && RIME_API_AVAILABLE(api_, select_code_choice)) {
        if (!api_->select_code_choice(session_, tab.start, tab.end, tab.replacement.c_str()))
            return false;
        const auto raw = text(api_->get_input(session_));
        clearCodeChoices();
        if (tab.start <= raw.size() && raw.compare(tab.start, tab.replacement.size(), tab.replacement) == 0)
            selectedCodePrefix_ = raw.substr(0, tab.start + tab.replacement.size());
        return true;
    }
#endif
    const auto select = legacyTabs(api_).select;
    return select && select(session_, 0, tab.label.c_str(), tab.span);
}
}
