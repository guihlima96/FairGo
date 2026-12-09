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
    this.lastKnown = false,
    this.lowAccuracy = false,
    this.accuracyMeters,
    this.provider,
  });

  final double latitude, longitude;
  final bool approximate;
  final bool lastKnown;
  final bool lowAccuracy;
  final double? accuracyMeters;
  final String? provider;

  LocationCategory get category {
    if (lastKnown) return LocationCategory.lastKnown;
    if (lowAccuracy) return LocationCategory.lowAccuracy;
    if (approximate) return LocationCategory.approximate;
    return LocationCategory.precise;
  }
}

class LocationFailure extends LocationOutcome {
  const LocationFailure(this.issue);
  final LocationIssue issue;
}

class DriverLocation {
  const DriverLocation();
  static const channel = MethodChannel('br.fairgo.driver/location');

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
        return LocationFix(
          latitude,
          longitude,
          approximate,
          lastKnown: map['lastKnown'] == true,
          lowAccuracy: map['lowAccuracy'] == true,
          accuracyMeters: rawAccuracy is num ? rawAccuracy.toDouble() : null,
          provider: map['provider'] is String
              ? map['provider'] as String
              : null,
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
