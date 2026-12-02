import 'package:flutter/services.dart';

enum LocationIssue { denied, blocked, disabled, unavailable }

sealed class LocationOutcome {
  const LocationOutcome();
}

class LocationFix extends LocationOutcome {
  const LocationFix(this.latitude, this.longitude, this.approximate);
  final double latitude, longitude;
  final bool approximate;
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
        'latitude': double latitude,
        'longitude': double longitude,
        'approximate': bool approximate,
      }) {
        return LocationFix(latitude, longitude, approximate);
      }
      return LocationFailure(switch (result) {
        'denied' => LocationIssue.denied,
        'blocked' => LocationIssue.blocked,
        'disabled' => LocationIssue.disabled,
        _ => LocationIssue.unavailable,
      });
    } on PlatformException {
      return const LocationFailure(LocationIssue.unavailable);
    }
  }

  Future<void> cancel() => channel.invokeMethod<void>('cancel');
}
