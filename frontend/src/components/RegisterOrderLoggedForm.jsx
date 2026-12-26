import { useTranslation } from "react-i18next";
import { createOrder } from "../api/orderService";
import { useAuth } from "../auth/AuthContextValue";
import useCreateBooking from "../hooks/useCreateBooking";
import BookingForm from "./BookingForm";

const RegisterOrderLoggedForm = ({ onSuccess }) => {
  const { user } = useAuth();
  const { t } = useTranslation();
  const queryKeys = [["orders"]];
  if (user?.id) queryKeys.push(["userDetails", user.id]);

  const { createBooking, isPending, canRetry, resetAttempt, uncertainBookings, retryBooking } = useCreateBooking({
    createOrder,
    queryKeys,
    onSuccess,
  });

  return (
    <BookingForm
      variant="logged"
      timeLabel={t("orders.selectTimeFull")}
      isPending={isPending}
      uncertainBookings={uncertainBookings}
      onRetryBooking={retryBooking}
      onSelectionChange={resetAttempt}
      canRetry={canRetry}
      onSubmit={createBooking}
    />
  );
};

export default RegisterOrderLoggedForm;
