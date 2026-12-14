use tunar_core::api::{
    IntervalRatioSet, MetronomePreset, MetronomePresetError, ProFeature, ReferenceTimbre,
    TickAccent, decode_metronome_presets_json, default_metronome_presets,
    encode_metronome_presets_json, evaluate_entitlement, grant_rewarded_trial, is_feature_unlocked,
    is_metronome_sound_pro, is_string_tuning_pro, is_wind_variant_pro, list_interval_references,
    list_pro_features, list_tool_tones, list_tunings, reference_tone_profile,
    validate_metronome_preset,
};

#[test]
fn entitlement_lifecycle_and_trial_cap_work_end_to_end() {
    let now = 1_700_000_000_u64;
    let free = evaluate_entitlement(false, None, now);
    assert_eq!(free.tier, tunar_core::entitlement::EntitlementTier::Free);
    assert!(free.ads_enabled);
    assert_eq!(free.remaining_trial_seconds, 0);

    let all_features = list_pro_features();
    assert_eq!(all_features.len(), 10);
    for spec in &all_features {
        assert!(!is_feature_unlocked(free, spec.feature));
    }

    // 观看激励广告获取 24 小时试用
    let exp1 = grant_rewarded_trial(None, now, 86_400);
    assert_eq!(exp1, now + 86_400);
    let trial = evaluate_entitlement(false, Some(exp1), now);
    assert_eq!(trial.tier, tunar_core::entitlement::EntitlementTier::Trial);
    assert!(!trial.ads_enabled);
    assert_eq!(trial.remaining_trial_seconds, 86_400);
    assert!(is_feature_unlocked(
        trial,
        ProFeature::MicrotonalTemperament
    ));
    assert!(is_feature_unlocked(trial, ProFeature::ReferenceTonePro));

    // 连续叠加激励试用不得超过 7 天上限（604,800 秒）
    let mut exp = Some(exp1);
    for _ in 0..10 {
        exp = Some(grant_rewarded_trial(exp, now, 86_400));
    }
    assert_eq!(exp, Some(now + 604_800));

    // 试用过期后自动回退到免费版
    let expired = evaluate_entitlement(false, Some(exp1), exp1 + 1);
    assert_eq!(expired.tier, tunar_core::entitlement::EntitlementTier::Free);
    assert!(expired.ads_enabled);

    // 永久买断优先于过期试用并永久去广告
    let lifetime = evaluate_entitlement(true, Some(exp1), exp1 + 1);
    assert_eq!(
        lifetime.tier,
        tunar_core::entitlement::EntitlementTier::LifetimePro
    );
    assert!(!lifetime.ads_enabled);
    for spec in &all_features {
        assert!(is_feature_unlocked(lifetime, spec.feature));
    }
}

#[test]
fn free_vs_pro_boundaries_match_instrument_and_sound_rules() {
    assert!(!is_string_tuning_pro(
        "guitar".to_string(),
        "standard".to_string()
    ));
    assert!(is_string_tuning_pro(
        "guitar".to_string(),
        "open_d".to_string()
    ));
    assert!(is_string_tuning_pro(
        "guqin".to_string(),
        "qingshang".to_string()
    ));
    assert!(!is_wind_variant_pro(
        "zhudi".to_string(),
        "d_qudi_d6".to_string()
    ));
    assert!(!is_wind_variant_pro(
        "dongxiao".to_string(),
        "g_xiao_x8".to_string()
    ));
    assert!(!is_wind_variant_pro(
        "shakuhachi".to_string(),
        "shaku_1_8".to_string()
    ));
    assert!(is_wind_variant_pro(
        "zhudi".to_string(),
        "c_qudi_d6".to_string()
    ));

    for free_sound in ["click", "bell", "wood_block", "woodBlock", "beep"] {
        assert!(!is_metronome_sound_pro(free_sound.to_string()));
    }
    for pro_sound in ["rimshot", "marimba", "tabla_na", "cowbell"] {
        assert!(is_metronome_sound_pro(pro_sound.to_string()));
    }
}

#[test]
fn metronome_presets_round_trip_and_reject_invalid_inputs() {
    let mut presets = default_metronome_presets();
    assert_eq!(presets.len(), 4);

    let custom = MetronomePreset {
        id: " custom_1 ".to_string(),
        name: "  八六拍慢练  ".to_string(),
        bpm: 96.5,
        beats_per_bar: 6,
        beat_unit: 8,
        accents: vec![
            TickAccent::Accent,
            TickAccent::Normal,
            TickAccent::Normal,
            TickAccent::Accent,
            TickAccent::Normal,
            TickAccent::Normal,
        ],
        accent_sound_id: "bell".to_string(),
        normal_sound_id: "click".to_string(),
    };
    let normalized = validate_metronome_preset(custom).expect("valid preset");
    assert_eq!(normalized.id, "custom_1");
    assert_eq!(normalized.name, "八六拍慢练");
    presets.push(normalized);

    let json = encode_metronome_presets_json(presets.clone()).expect("encode json");
    assert!(!json.contains("schema_version"));
    let decoded = decode_metronome_presets_json(json).expect("decode json");
    assert_eq!(decoded.len(), 5);
    assert_eq!(decoded[4].name, "八六拍慢练");

    let empty_name = validate_metronome_preset(MetronomePreset {
        name: "   ".to_string(),
        ..presets[0].clone()
    });
    assert!(matches!(empty_name, Err(MetronomePresetError::EmptyName)));

    let invalid_bpm = validate_metronome_preset(MetronomePreset {
        bpm: 20.0,
        ..presets[0].clone()
    });
    assert!(matches!(invalid_bpm, Err(MetronomePresetError::InvalidBpm)));

    let too_many: Vec<_> = (0..33)
        .map(|i| MetronomePreset {
            id: format!("p_{i}"),
            name: format!("预设 {i}"),
            ..presets[0].clone()
        })
        .collect();
    assert!(matches!(
        encode_metronome_presets_json(too_many),
        Err(MetronomePresetError::TooManyPresets)
    ));
}

#[test]
fn reference_profiles_intervals_tools_and_tunings_meet_commercial_specs() {
    let pure = reference_tone_profile(440.0, 48_000.0, ReferenceTimbre::PureSine, 1.5);
    assert_eq!(pure.harmonic_gains, vec![0.72]);
    assert!((pure.volume - 1.0).abs() < 1e-6);

    let warm = reference_tone_profile(440.0, 48_000.0, ReferenceTimbre::WarmHarmonic, 0.5);
    assert_eq!(warm.harmonic_gains.len(), 4);
    assert!(warm.harmonic_gains[1] > 0.0);
    assert!(warm.harmonic_gains.iter().sum::<f32>() <= 1.0001);

    let just = list_interval_references(440.0, 440.0, IntervalRatioSet::JustIntonation);
    assert_eq!(just.len(), 9);
    let fifth = just.iter().find(|i| i.id == "perfect_fifth").unwrap();
    assert!((fifth.frequency_hz - 660.0).abs() < 1e-6);
    assert!((fifth.cents_vs_12tet - 1.955).abs() < 0.05);

    let pentatonic =
        list_interval_references(440.0, 440.0, IntervalRatioSet::PythagoreanPentatonic);
    assert_eq!(pentatonic.len(), 6);

    let tools = list_tool_tones();
    assert_eq!(tools.len(), 2);
    assert_eq!(tools[0].id, "acoustic_100hz");
    assert_eq!(tools[1].id, "acoustic_1000hz");
    for t in &tools {
        assert!(!t.display_name.contains("晕车"));
        assert!(!t.summary.contains("医疗"));
    }

    let guitar = list_tunings("guitar".to_string());
    assert_eq!(guitar.len(), 8);
    assert!(guitar.iter().any(|t| t.id == "open_d"));
    assert!(guitar.iter().any(|t| t.id == "full_step_down"));
    assert!(guitar.iter().any(|t| t.id == "drop_c"));

    let guqin = list_tunings("guqin".to_string());
    assert_eq!(guqin.len(), 6);
    assert!(guqin.iter().any(|t| t.id == "qingshang"));
    assert!(guqin.iter().any(|t| t.id == "wuyi"));
    assert!(guqin.iter().any(|t| t.id == "manshang"));
}
