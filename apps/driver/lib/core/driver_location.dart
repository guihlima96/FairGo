import 'package:flutter/services.dart';

enum LocationIssue { denied, blocked, disabled, timeout, unavailable }

enum LocationCategory { precise, approximate, lowAccuracy, lastKnown }

sealed class LocationOutcome {
  const LocationOutcome();
}

class LocationFix extends LocationOutcome {
  const LocationFix(
    this.latitude,
    this.longitude,
    this.approximate, {
    this.permissionApproximate = false,
    this.lowAccuracy = false,
    this.lastKnown = false,
    this.accuracyMeters,
    this.provider,
    this.ageMs,
    this.durationMs,
    this.obtainedAt,
  });

  final double latitude, longitude;
  final bool approximate;
  final bool permissionApproximate;
  final bool lowAccuracy;
  final bool lastKnown;
  final double? accuracyMeters;
  final String? provider;
  final int? ageMs;
  final int? durationMs;
  final DateTime? obtainedAt;

  LocationCategory get category {
    if (lastKnown) return LocationCategory.lastKnown;
    if (lowAccuracy) return LocationCategory.lowAccuracy;
    if (approximate || permissionApproximate) {
      return LocationCategory.approximate;
    }
    return LocationCategory.precise;
  }

  bool isExpired(DateTime now, {Duration maxAge = const Duration(minutes: 2)}) {
    final recorded = obtainedAt;
    if (recorded == null) return false;
    final elapsed = now.difference(recorded);
    if (elapsed.isNegative) return true;
    return elapsed + Duration(milliseconds: ageMs ?? 0) > maxAge;
  }
}

class LocationFailure extends LocationOutcome {
  const LocationFailure(this.issue);
  final LocationIssue issue;
}

class DriverLocation {
  const DriverLocation({this.clock = DateTime.now});

  static const channel = MethodChannel('br.fairgo.driver/location');
  final DateTime Function() clock;

  Future<LocationOutcome> current() async {
    try {
      final result = await channel.invokeMethod<Object>('current');
      if (result case {
        'latitude': final num rawLatitude,
        'longitude': final num rawLongitude,
        'approximate': final bool approximate,
      }) {
        final latitude = rawLatitude.toDouble();
        final longitude = rawLongitude.toDouble();
        if (!latitude.isFinite ||
            !longitude.isFinite ||
            latitude < -90 ||
            latitude > 90 ||
            longitude < -180 ||
            longitude > 180) {
          return const LocationFailure(LocationIssue.unavailable);
        }
        final map = result as Map;
        final rawAccuracy = map['accuracyMeters'];
        final rawAge = map['ageMs'];
        final rawDuration = map['durationMs'];
        return LocationFix(
          latitude,
          longitude,
          approximate,
          permissionApproximate: map['permissionApproximate'] == true,
          lowAccuracy: map['lowAccuracy'] == true,
          lastKnown: map['lastKnown'] == true,
          accuracyMeters: rawAccuracy is num ? rawAccuracy.toDouble() : null,
          provider: map['provider'] is String
              ? map['provider'] as String
              : null,
          ageMs: rawAge is num ? rawAge.toInt() : null,
          durationMs: rawDuration is num ? rawDuration.toInt() : null,
          obtainedAt: clock(),
        );
      }
      return LocationFailure(switch (result) {
        'denied' => LocationIssue.denied,
        'blocked' => LocationIssue.blocked,
        'disabled' => LocationIssue.disabled,
        'timeout' => LocationIssue.timeout,
        _ => LocationIssue.unavailable,
      });
    } on PlatformException {
      return const LocationFailure(LocationIssue.unavailable);
    }
  }

  Future<void> cancel() => channel.invokeMethod<void>('cancel');
}
