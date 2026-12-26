/* SPDX-License-Identifier: LGPL-2.1-or-later */
#include "engine.h"
#include "rime-extensions.h"
#include <algorithm>
#include <iterator>
#include <memory>
#include <string_view>

namespace direct_rime {
namespace {
bool boundary(std::string_view input, size_t pos) {
    return pos <= input.size() && (pos == input.size() ||
        (static_cast<unsigned char>(input[pos]) & 0xc0) != 0x80);
}

std::vector<Tab> readTabs(const RimeCodeChoiceGraph& graph, std::string_view raw,
                          size_t from, size_t caret) {
    if (!graph.nodes) return {};
    std::vector<Tab> result;
    result.reserve(graph.num_nodes);
    std::u16string decoded;
    for (size_t i = 0; i < graph.num_nodes; ++i) {
        const auto& node = graph.nodes[i];
        const auto& detail = node.detail;
        const auto& c = detail.choice;
        if (!node.primary || !c.label || !*c.label ||
            !c.replacement || !*c.replacement ||
            c.start < from || c.start >= c.end || c.end > caret ||
            !boundary(raw, c.start) || !boundary(raw, c.end) ||
            !utf16(c.label, decoded) || !utf16(c.replacement, decoded)) continue;
        std::string alias = detail.display_code ? detail.display_code : "";
        if (alias == c.label || !utf16(alias, decoded)) alias.clear();
        result.push_back({c.label, 0, c.start, c.end, c.replacement, std::move(alias)});
    }
    return result;
}
}  // namespace

bool hasCodeChoiceGraph(RimeApi* api) {
    const auto evo = evoApi(api);
    return evo.get_code_choice_graph && evo.free_code_choice_graph && evo.set_input_with_caret &&
           RIME_API_AVAILABLE(api, get_input) && RIME_API_AVAILABLE(api, get_caret_pos);
}

std::vector<Tab> Engine::positionedTabs(ChoiceRefresh refresh) {
    const auto evo = evoApi(api_);
    const bool readOnly = refresh == ChoiceRefresh::Display;
    const auto options = optionsRevision_.load();
    if (options != picker_.optionsRevision) picker_ = {};
    RimeCodeChoiceGraph graph{};
    std::unique_ptr<RimeCodeChoiceGraph, decltype(evo.free_code_choice_graph)> owner(
        &graph, evo.free_code_choice_graph);
    // Most layouts have no code choices. Avoid copying the raw input for them.
    const bool initial = picker_.selected.empty() && (!readOnly || picker_.input.empty());
    if (initial && (!evo.get_code_choice_graph(session_, 0, &graph) || !graph.num_nodes)) {
        picker_ = {};
        return {};
    }
    const size_t caret = api_->get_caret_pos(session_);
    const char* input = api_->get_input(session_);
    const std::string_view raw = input ? input : "";
    if (raw.empty() || !boundary(raw, caret)) {
        picker_ = {};
        return {};
    }
    const bool reuse = readOnly && options == picker_.optionsRevision &&
                       raw == picker_.input && caret == picker_.caret;
    if (!picker_.selected.empty() && !reuse) {
        const auto& last = picker_.selected.back();
        const auto limit = std::min({raw.size(), picker_.input.size(), last.end + size_t(last.usesFollowingByte)});
        const auto same = std::mismatch(raw.begin(), raw.begin() + limit, picker_.input.begin()).first;
        const auto unchanged = static_cast<size_t>(same - raw.begin());
        const auto changed = std::find_if(picker_.selected.begin(), picker_.selected.end(),
            [unchanged](const PickedCode& step) {
                return step.end > unchanged || (step.usesFollowingByte && step.end == unchanged);
            });
        picker_.selected.erase(changed, picker_.selected.end());
    }
    const auto after = std::upper_bound(picker_.selected.begin(), picker_.selected.end(), caret,
        [](size_t pos, const PickedCode& step) { return pos < step.end; });
    const size_t from = after == picker_.selected.begin() ? 0 : std::prev(after)->end;
    if (!reuse) {
        picker_.input.assign(raw);
        picker_.caret = caret;
        picker_.optionsRevision = options;
        picker_.tabs.clear();
        // After our own edit at the caret there is no suffix to query. On an
        // engine event also check whether a Chinese candidate confirmed a prefix.
        if (initial || from < caret || refresh == ChoiceRefresh::Context) {
            if (!initial && !evo.get_code_choice_graph(session_, from, &graph)) {
                picker_ = {};
                return {};
            }
            const auto editable = std::find_if(picker_.selected.begin(), picker_.selected.end(),
                [&](const PickedCode& step) { return step.start >= graph.editable_start; });
            picker_.selected.erase(picker_.selected.begin(), editable);
            picker_.tabs = readTabs(graph, picker_.input, from, caret);
        }
    }
    return picker_.tabs;
}

bool Engine::applyCodeChoice(const Tab& choice) {
    const auto evo = evoApi(api_);
    const auto caret = api_->get_caret_pos(session_);
    const char* input = api_->get_input(session_);
    if (!input || picker_.input != input || caret != picker_.caret ||
        optionsRevision_.load() != picker_.optionsRevision || choice.start >= choice.end ||
        choice.end > caret) return false;
    std::string finalInput(input);
    finalInput.replace(choice.start, choice.end - choice.start, choice.replacement);
    if (finalInput == input) return false;
    const size_t end = choice.start + choice.replacement.size();
    const size_t newCaret = caret - choice.end + end;
    // A script choice immediately before a typed separator leaves that byte
    // outside its range. If the user deletes it, the old replacements expire.
    const bool usesFollowingByte = choice.end < picker_.input.size() &&
            choice.replacement.size() >= choice.label.size() &&
            choice.replacement.compare(choice.replacement.size() - choice.label.size(),
                                       choice.label.size(), choice.label) == 0;
    const PickedCode step{choice.start, end, usesFollowingByte};
    auto& selected = picker_.selected;
    if (selected.size() == selected.capacity()) selected.reserve(2 * selected.size() + 1);
    if (!evo.set_input_with_caret(session_, finalInput.c_str(), newCaret)) return false;
    const auto first = std::find_if(selected.begin(), selected.end(),
        [&](const PickedCode& item) { return item.end > choice.start; });
    const auto after = std::find_if(first, selected.end(),
        [&](const PickedCode& item) { return item.start >= choice.end; });
    const auto insert = selected.erase(first, after);
    for (auto it = insert; it != selected.end(); ++it) {
        it->start = it->start - choice.end + end;
        it->end = it->end - choice.end + end;
    }
    selected.insert(insert, step);
    picker_.input = std::move(finalInput);
    picker_.caret = newCaret;
    return true;
}
}  // namespace direct_rime
